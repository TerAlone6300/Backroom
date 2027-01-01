package com.backrooms.game
// Renderer.kt - the raycasting renderer. Shared by desktop and Android (pure Kotlin/JVM, no AWT/Android imports).
import kotlin.math.*

// ---------- Renderer: textured raycaster, pooled lighting, fog, look up/down, entities ----------
private val SINT = DoubleArray(4096) { sin(it * 2 * PI / 4096) }
/** Table sine for cosmetic shimmer (water); accuracy does not matter there, speed does. */
private fun fsin(x: Double) = SINT[(x * (4096 / (2 * PI))).toInt() and 4095]

/** Floor/ceiling rows, wall columns and the post pass are split over up to `threads` threads (the caller works too). */
class Renderer(val W: Int = FRAME_W, val H: Int = FRAME_H, threads: Int = min(4, Runtime.getRuntime().availableProcessors())) {
    private val zb = DoubleArray(W)
    private val vig = IntArray(W * H)
    private val camX = DoubleArray(W) { 2.0 * it / W - 1 }
    private var grain = 1234567
    private var frame = 0
    private var spec: LevelSpec = Level00Threshold; private var zonesOn = false
    private var smoothLight = false // High quality, indoor levels
    private var lpx = 0.0; private var lpy = 0.0; private var lant = 0.0; private var pres = 0.0
    private val nt = max(1, threads)
    /** Optional asset reader so .bbmodel files (e.g. Almond Water) can be loaded from Android assets or desktop resources. */
    var assetReader: (String) -> java.io.InputStream? = { path ->
        javaClass.classLoader?.getResourceAsStream(path) ?: javaClass.classLoader?.getResourceAsStream("assets/$path")
    }
    /** Pixel-sized effects (HUD, head bob, glitch, sway) were drawn for a 270-line frame: this scales them to H. */
    private val ps = H / 270.0
    private fun u(n: Int) = (n * ps).roundToInt()
    private fun horizon(g: Game) = (H / 2 + sin(g.bob) * g.bobAmp * 3.0 * ps + g.pitch * H * 0.5).toInt()
    private val pool = if (nt > 1) java.util.concurrent.Executors.newFixedThreadPool(nt - 1) { r -> Thread(r).also { it.isDaemon = true } } else null

    /** Per-thread lamp memo: a lamp's brightness (flicker) is worked out once per frame instead of once per pixel. */
    private inner class Lamps {
        val kx = IntArray(256); val ky = IntArray(256); val fr = IntArray(256); val v = DoubleArray(256)
        var mx = 0; var my = 0; var mv = 1.0; var mf = -1
        var zx = Int.MIN_VALUE; var zy = 0; var zv = 1.0 // memo of the blackout factor of the last lamp cell
        fun zone(sp: LevelSpec, d: LevelDef, x: Int, y: Int): Double {
            if (x == zx && y == zy) return zv
            zx = x; zy = y; zv = sp.darkness((x * d.period + d.lamp0).toInt(), (y * d.period + d.lamp0).toInt()); return zv
        }
        val hmx = IntArray(8); val hmy = IntArray(8); val hsd = IntArray(8); val hht = IntArray(8); val hpp = DoubleArray(8) // wall hits along one city ray
        // smooth lighting: flicker and blackout factor of the four lamps (x, y) .. (x + 1, y + 1) round the last point
        var qf = -1; var qx = 0; var qy = 0; val ql = DoubleArray(4); val qz = DoubleArray(4)
        var same = false // all four alike (the usual case): nothing to blend
        fun around(sp: LevelSpec, d: LevelDef, x: Int, y: Int, t: Double, zones: Boolean) {
            if (qf == frame && x == qx && y == qy) return
            qf = frame; qx = x; qy = y
            for (i in 0..3) {
                val ax = x + (i and 1); val ay = y + (i shr 1)
                ql[i] = at(d.id, ax, ay, t); qz[i] = if (zones) zone(sp, d, ax, ay) else 1.0
            }
            same = ql[0] == ql[1] && ql[0] == ql[2] && ql[0] == ql[3] && qz[0] == qz[1] && qz[0] == qz[2] && qz[0] == qz[3]
        }
        fun at(lv: Int, x: Int, y: Int, t: Double): Double {
            if (mf == frame && x == mx && y == my) return mv // neighbouring pixels almost always share the lamp
            val i = ((x * 73856093) xor (y * 19349663)) and 255
            val r = if (fr[i] == frame && kx[i] == x && ky[i] == y) v[i]
                    else (flick(lv, x, y, t) * spook(x, y, t)).also { kx[i] = x; ky[i] = y; fr[i] = frame; v[i] = it }
            mf = frame; mx = x; my = y; mv = r
            return r
        }
    }
    private val bands = Array(nt) { Lamps() }
    // indoor ambient occlusion: one bit per wall cell round the camera, and the wall shade by height
    private val wallBits = LongArray(2 * Scene.WIN_R + 1); private var winX = 0; private var winY = 0
    private val wallShade = IntArray(256) { (Shading.wallShade((it + 0.5) / 256) * 256).toInt() }

    // indoor walls are cast before anything is drawn, so floor and ceiling pixels hidden behind them are never worked out
    private val walls by lazy { Array(W) { Wall() } }
    private val solidFrom = IntArray(W); private val solidTo = IntArray(W) // rows [from, to) that the wall covers completely

    /** How the water changes the light on the floor at (wx, wy); scene.glsl does the same. */
    private fun ripple(kind: Int, wx: Double, wy: Double, t: Double): Double {
        val still = 0.85 + 0.2 * fsin(wx * 9 + t * 1.5) * fsin(wy * 9 + t * 1.1)
        if (kind == 1) return still
        val swell = max(0.0, fsin(t * 0.42)); val crest = max(0.0, fsin((wx * 0.8 + wy * 0.6) * 1.7 - t * 3.2))
        val wave = swell * swell * swell * swell * crest * crest * crest * crest // a larger one, about every 15 s
        return still + 0.14 * fsin((wx + wy) * 5 - t * 2.3) + 1.1 * wave
    }

    private fun scanWalls(lv: Int, x: Double, y: Double) {
        winX = floor(x).toInt() - Scene.WIN_R; winY = floor(y).toInt() - Scene.WIN_R
        for (j in wallBits.indices) {
            var row = 0L
            for (i in wallBits.indices) if (isWall(lv, winX + i, winY + j)) row = row or (1L shl i)
            wallBits[j] = row
        }
    }

    /** The wall neighbours of a cell, as [Shading.corner] wants them. */
    private fun nearWalls(ix: Int, iy: Int): Int {
        val cx = ix - winX; val cy = iy - winY
        if (cx < 1 || cy < 1 || cx >= wallBits.size - 1 || cy >= wallBits.size - 1) return 0
        val up = (wallBits[cy - 1] shr (cx - 1)).toInt(); val mid = (wallBits[cy] shr (cx - 1)).toInt(); val down = (wallBits[cy + 1] shr (cx - 1)).toInt()
        // bit 0 of each is the column to the west, bit 1 this one, bit 2 the one to the east
        return (mid and 1) or ((mid and 4) shr 1) or ((up and 2) shl 1) or ((down and 2) shl 2) or
            ((up and 1) shl 4) or ((up and 4) shl 3) or ((down and 1) shl 6) or ((down and 4) shl 5) or ((mid and 2) shl 7)
    }

    /** What one screen column of an indoor level sees. */
    private class Wall(var set: Int = 0, var u: Double = 0.0, var br: Double = 0.0, var perp: Double = 0.0, var lineH: Double = 0.0,
                       var l16: Int = 0, var unstable: Boolean = false)

    /** The wall DDA of one column (render() and buildScene() both use it). set: 0 level, 1 Manila Room, 2 the level's other wallpaper,
     *  3 + kind an arrow of Level 378. */
    private fun castWall(lv: Int, d: LevelDef, lp: Lamps, x: Double, y: Double, rx: Double, ry: Double, pl: Double, vs: Double,
                         fk: Double, gl: Double, t: Double, hasAlt: Boolean, out: Wall) {
        var mapX = floor(x).toInt(); var mapY = floor(y).toInt()
        val ddx = abs(1 / rx); val ddy = abs(1 / ry)
        val stepX = if (rx < 0) -1 else 1; val stepY = if (ry < 0) -1 else 1
        var sdx = if (rx < 0) (x - mapX) * ddx else (mapX + 1 - x) * ddx
        var sdy = if (ry < 0) (y - mapY) * ddy else (mapY + 1 - y) * ddy
        var side = 0; var n = 0
        while (n++ < Settings.ddaSteps()) {
            if (sdx < sdy) { sdx += ddx; mapX += stepX; side = 0 } else { sdy += ddy; mapY += stepY; side = 1 }
            if (isWall(lv, mapX, mapY)) break
        }
        val man = lv == 0 && Manila.inBox(mapX, mapY)
        val fx = if (side == 0) mapX - stepX else mapX; val fy = if (side == 1) mapY - stepY else mapY // the open cell the face is seen from
        val perp = (if (side == 0) sdx - ddx else sdy - ddy).coerceAtLeast(0.05)
        val hx = x + perp * rx; val hy = y + perp * ry
        val along = (if (side == 0) hy else hx).let { it - floor(it) }
        var br = (if (man) 1.05 else lightAt(d, lp, hx, hy, t) * gl) / (1 + perp * perp * fk) * (if (side == 1) 0.82 else 1.0)
        if (Settings.effectsOn()) br *= Shading.innerCorner(along,
            if (side == 0) isWall(lv, fx, mapY - 1) else isWall(lv, mapX - 1, fy),
            if (side == 0) isWall(lv, fx, mapY + 1) else isWall(lv, mapX + 1, fy))
        val lineH = H * vs / perp
        // rooms are 6 cells: each one has its own paper
        out.set = if (man) 1 else if (hasAlt && h(Math.floorDiv(fx, 6), Math.floorDiv(fy, 6), 57) < 0.4) 2 else 0
        out.u = if ((side == 0 && rx > 0) || (side == 1 && ry < 0)) 1.0 - along else along
        if (lv == LV_FLOODED) {
            val arrow = Arrows.at(mapX, mapY, if (side == 0) -stepX else 0, if (side == 1) -stepY else 0)
            if (arrow >= 0) { out.set = 3 + arrow / 2; if (arrow and 1 != 0) out.u = 1.0 - out.u }
        }
        out.br = br; out.perp = perp; out.lineH = lineH; out.unstable = unstable(lv, mapX, mapY)
        out.l16 = Shading.lod16((HI_SIZE / lineH) * (HI_SIZE * 2 * perp * pl / (W * abs(if (side == 0) rx else ry))))
    }
    private val rowTmp = IntArray(W)
    private val colU = IntArray(W); private val rowV = IntArray(H) // city sky lookup: azimuth per column, elevation per row
    // rich open worlds (a sun): fractional sky lookup for a smooth sky, haze colour per column, sun direction, light shafts + pollen
    private val colUf = DoubleArray(W); private val rowVf = DoubleArray(H); private val hazeC = IntArray(W)
    private var rich = false; private var sunDx = 0.0; private var sunDy = 0.0; private var sunEl = 0.0
    private var skyW = 2048; private var skyH = 256
    private val atmo = Atmosphere(W, H)
    private val bakes = HashMap<Int, TerrainBake>()
    private var bake: TerrainBake? = null; private var bakeFrom = 0.0
    private fun bakeFor(lv: Int, ow: OpenWorld, ts: TexSet, x: Double, y: Double): TerrainBake = bakes.getOrPut(lv) { TerrainBake(ow, ts.floor).also { it.prewarm(x, y) } }
    /** The mesh path's own bake: dim is part of its colours (the shader has no per-cell light), while the raycaster's bake leaves it to the pixel loop. */
    private val meshBakes = HashMap<Int, TerrainBake>()
    private fun meshBakeFor(lv: Int, ow: OpenWorld, ts: TexSet, x: Double, y: Double): TerrainBake = meshBakes.getOrPut(lv) { TerrainBake(ow, ts.floor, true).also { it.prewarm(x, y) } }
    /** What the sky looks like under rock (tunnels, caves: OpenWorld.roofed): one flat colour, same size as the world's sky so the presenters swap it like any sky. */
    private val roofSkies = HashMap<OpenWorld, IntArray>()
    /** The wall atlas the GPU gets: [OpenWorld.tex] and, when some texels glow (alpha 0xFE: lit windows), a second half of masks (white = glowing texel) so the shader keeps them out of the lamp light. [maskBase] = layers before the masks (0 = no masks). */
    private class MeshAtlas(val layers: Array<IntArray>, val maskBase: Int)
    private val meshAtlases = HashMap<OpenWorld, MeshAtlas>()
    private fun meshAtlas(ow: OpenWorld): MeshAtlas = meshAtlases.getOrPut(ow) {
        val tex = ow.tex; val n = tex.size
        if (tex.none { l -> l.any { (it ushr 24) == 0xFE } }) MeshAtlas(tex, 0)
        else MeshAtlas(Array(n * 2) { i -> if (i < n) tex[i] else IntArray(4096) { j -> if ((tex[i - n][j] ushr 24) == 0xFE) -1 else 0xFF000000.toInt() } }, n)
    }
    private fun roofSky(ow: OpenWorld): IntArray = roofSkies.getOrPut(ow) { IntArray(ow.skyW * ow.skyH).also { java.util.Arrays.fill(it, ow.roofColor) } }

    /** body(band, from, to) over [0, n) in `nt` slices; the last slice runs on the calling thread. */
    /** Stops the worker threads. Call it when this Renderer is replaced (the frame size changed). */
    fun close() { pool?.shutdown() }

    private fun par(n: Int, body: (Int, Int, Int) -> Unit) {
        val p = pool
        if (p == null) { body(0, 0, n); return }
        val fs = ArrayList<java.util.concurrent.Future<*>>(nt)
        for (b in 0 until nt - 1) { val from = n * b / nt; val to = n * (b + 1) / nt; fs.add(p.submit(Runnable { body(b, from, to) })) }
        body(nt - 1, n * (nt - 1) / nt, n)
        for (f in fs) f.get()
    }

    init {
        for (y in 0 until H) for (x in 0 until W) {
            val nx = (x - W / 2.0) / (W / 2.0); val ny = (y - H / 2.0) / (H / 2.0)
            vig[y * W + x] = ((1 - 0.38 * (nx * nx + ny * ny)).coerceIn(0.3, 1.0) * 256).toInt()
        }
    }

    private fun sq(a: Double) = a * a
    private fun segd(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double { // distance from a point to a segment
        val dx = bx - ax; val dy = by - ay; val t = (((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }
    private fun blend(a: Int, b: Int, t: Int): Int { if (overlayOnly && (a ushr 24) == 0) return (t.coerceIn(0, 255) shl 24) or (b and 0xFFFFFF) // over a transparent pixel: keep the alpha
        val u = 256 - t
        return pack((((a shr 16) and 255) * u + ((b shr 16) and 255) * t) shr 8, (((a shr 8) and 255) * u + ((b shr 8) and 255) * t) shr 8, ((a and 255) * u + (b and 255) * t) shr 8) }

    private var overlayOnly = false
    /**
     * Only what the GPU does not draw from voxel meshes: sprites (other players, entities), pollen and petals, the HUD. Everything else stays transparent
     * (alpha 0); translucent pixels keep their alpha. Used together with [buildMesh]; same camera, same wall distances for the sprites' occlusion.
     */
    fun renderOverlay(px: IntArray, g: Game, t: Double, others: Collection<DoubleArray>, hud: Boolean = true, skins: Map<Int, RemotePlayerSkin> = emptyMap()) {
        overlayOnly = true
        try { java.util.Arrays.fill(px, 0, W * H, 0); render(px, g, t, others, hud, skins) } finally { overlayOnly = false }
    }
    private val chunkCaches = HashMap<Int, ChunkCache>()
    private val coarseBuf = IntArray(64 * 64)
    /**
     * The GPU version of an open-world frame: wall meshes + baked ground + sky, drawn by the presenter. Returns null when the world does not take
     * this path (then the CPU raycaster draws, as before). Sprites and the post effects are not part of it (the presenter composites the CPU overlay).
     */
    fun buildMesh(g: Game, t: Double): MeshFrame? {
        val lv = g.level; val spec = levelSpec(lv); val ow = spec.world ?: return null
        if (!ow.gpuMesh || !Settings.filterOn() || ow.bakeFrom == null) return null
        val lampMode = if (ow.litByLamps) Settings.gpuLamps else 0 // 0 = flat light, 1 = nearest lamp, 2 = lamps blended evenly (mesh.glsl lightAt)
        if (lampMode > 0 && spec.zones) return null                  // blackout zones are not in the shader: the raycaster draws those worlds
        val d = levelDef(lv); val ts = texOf(lv); val x = g.x; val y = g.y
        val bk = meshBakeFor(lv, ow, ts, x, y); bk.update(x, y)
        val sn = ow.sun
        val sky = if (ow.roofed(floor(x).toInt(), floor(y).toInt())) roofSky(ow) else ow.sky // the raycaster paints rock overhead instead of the sky there
        val detail = if (Settings.quality >= Settings.Q_HIGH) 1 else 0
        chunkCaches[lv]?.let { if (it.detail != detail) { it.close(); chunkCaches.remove(lv) } }   // Quality changed: the plants are built again with the other number of facets (same plants, same places)
        val cc = chunkCaches.getOrPut(lv) { ChunkCache(ow, lv).also { c -> c.detail = detail; c.rich = sn != null; c.sunX = if (sn != null) cos(sn.azimuth) else 0.0; c.sunY = if (sn != null) sin(sn.azimuth) else 0.0; c.prewarm(x, y) } }
        val chunks = cc.visible(x, y, 72.0)
        val dx = cos(g.a); val dy = sin(g.a); val pl = tan(Math.toRadians(Settings.fov.toDouble()) / 2.0); val vs = 0.66 / pl; val hz = horizon(g)
        val u = FloatArray(MeshFrame.UNIFORMS)
        val gl = if (sin(t * 2.7) * sin(t * 13.1) > 0.985) 0.75 else 1.0
        u[0] = W.toFloat(); u[1] = H.toFloat(); u[2] = x.toFloat(); u[3] = y.toFloat()
        u[4] = g.camH.toFloat(); u[5] = vs.toFloat(); u[6] = hz.toFloat(); u[7] = pl.toFloat()
        u[8] = dx.toFloat(); u[9] = dy.toFloat(); u[10] = (-dy * pl).toFloat(); u[11] = (dx * pl).toFloat()
        u[12] = gl.toFloat(); u[13] = (d.fogK * Settings.fogScale).toFloat(); u[14] = (ow.hazeK * Settings.fogScale).toFloat(); u[15] = (d.ambient * gl).toFloat()
        u[16] = d.tint[0] / 255f; u[17] = d.tint[1] / 255f; u[18] = d.tint[2] / 255f; u[19] = if (sn != null) sn.azimuth.toFloat() else -99f
        val hc = ow.haze; u[20] = ((hc shr 16) and 255) / 255f; u[21] = ((hc shr 8) and 255) / 255f; u[22] = (hc and 255) / 255f; u[23] = if (sn != null) 1f else 0f
        val sc = sn?.color ?: 0xFFFFFF; u[24] = ((sc shr 16) and 255) / 255f; u[25] = ((sc shr 8) and 255) / 255f; u[26] = (sc and 255) / 255f; u[27] = ow.skyH.toFloat()
        u[28] = ow.skyW.toFloat()
        val at = meshAtlas(ow)
        u[32] = d.lamp0.toFloat(); u[33] = d.ip.toFloat(); u[34] = d.falloff.toFloat(); u[35] = d.ambient.toFloat()
        u[38] = lampMode.toFloat(); u[39] = d.lantern.toFloat(); u[40] = d.period.toFloat(); u[41] = at.maskBase.toFloat(); u[42] = t.toFloat()
        if (lampMode > 0) { // flicker (and the stutter near entities) of the lamps round the player, worked out here: a shader cannot
            this.spec = spec; zonesOn = false; smoothLight = false; for (b in bands) b.zx = Int.MIN_VALUE
            frame++; lpx = x; lpy = y; lant = d.lantern; pres = g.presence
            val kx0 = floor((x - d.lamp0) * d.ip + 0.5).toInt() - MeshFrame.LAMP_R; val ky0 = floor((y - d.lamp0) * d.ip + 0.5).toInt() - MeshFrame.LAMP_R
            u[36] = kx0.toFloat(); u[37] = ky0.toFloat()
            val l0 = bands[0]
            for (j in 0 until MeshFrame.LAMP_W) for (i in 0 until MeshFrame.LAMP_W) u[MeshFrame.LAMPS + j * MeshFrame.LAMP_W + i] = l0.at(lv, kx0 + i, ky0 + j, t).toFloat()
        }
        val tiles = bk.snapshot(x, y, TerrainBake.RADIUS + 4.0)
        val tv = FloatArray(tiles.size * 6 * VoxelMesh.STRIDE); var n = 0
        val u0 = TerrainBake.PAD.toFloat() / TerrainBake.SZ; val u1 = (TerrainBake.PAD + TerrainBake.TILE * TerrainBake.RES).toFloat() / TerrainBake.SZ
        for (tl in tiles) {
            val wx0 = (tl.cx * TerrainBake.TILE).toFloat(); val wy0 = (tl.cy * TerrainBake.TILE).toFloat(); val wx1 = wx0 + TerrainBake.TILE; val wy1 = wy0 + TerrainBake.TILE; val ly = MeshFrame.layerOf(tl.cx, tl.cy).toFloat()
            fun v(px: Float, py: Float, uu: Float, vv: Float) { val o = n * VoxelMesh.STRIDE; tv[o] = px; tv[o + 1] = py; tv[o + 2] = 0f; tv[o + 3] = uu; tv[o + 4] = vv; tv[o + 5] = ly; tv[o + 6] = 1f; n++ }
            v(wx0, wy0, u0, u0); v(wx1, wy0, u1, u0); v(wx1, wy1, u1, u1); v(wx0, wy0, u0, u0); v(wx1, wy1, u1, u1); v(wx0, wy1, u0, u1)
        }
        val e = 140f; val fx = x.toFloat(); val fy = y.toFloat()
        val far = FloatArray(6 * VoxelMesh.STRIDE)
        run { val q = arrayOf(floatArrayOf(fx - e, fy - e), floatArrayOf(fx + e, fy - e), floatArrayOf(fx + e, fy + e), floatArrayOf(fx - e, fy - e), floatArrayOf(fx + e, fy + e), floatArrayOf(fx - e, fy + e))
            for (i in 0 until 6) { far[i * VoxelMesh.STRIDE] = q[i][0]; far[i * VoxelMesh.STRIDE + 1] = q[i][1]; far[i * VoxelMesh.STRIDE + 6] = 1f } }
        bk.coarseGrid(x, y, coarseBuf)
        val m = OpenCamera.matrix(x, y, g.camH, dx, dy, pl, vs, hz, H, 0.05, 160.0)
        val dgr = max(g.danger * g.danger * (0.5 + 0.5 * sin(t * (5 + 9 * g.danger))), g.halluc * 0.3 * (0.5 + 0.5 * sin(t * 1.9)))
        val fade = if (g.dead) (1 - g.deadT / 1.2).coerceIn(0.0, 1.0) else 1.0
        val post = floatArrayOf(fade.toFloat(), (1 + (g.near * 2).toInt()).toFloat(), (dgr * 180).toFloat(), ((g.noclip * g.noclip * 150) + g.flash * 255).toFloat())
        return MeshFrame(m, u, chunks, tv, n, far, tiles, coarseBuf.copyOf(), at.layers, sky, ow.skyW, ow.skyH, W, H, post)
    }

    /** City rows: above the horizon the star sky (no ceiling), below it street, sidewalk, grass, hazing into the horizon glow. */
    private fun openRows(ow: OpenWorld, px: IntArray, lp: Lamps, r0: Int, r1: Int, hz: Int, vs: Double, ch: Double, fk: Double, gl: Double, t: Double,
                         x: Double, y: Double, dx: Double, dy: Double, plX: Double, plY: Double, d: LevelDef, ts: TexSet) {
        val sky = ow.sky; val tn = d.tint; val roof = ow.roofed(floor(x).toInt(), floor(y).toInt()); val sw = skyW
        for (yy in r0 until r1) {
            val dr = yy - hz
            if (dr <= 0) {
                if (roof) for (xx in 0 until W) px[yy * W + xx] = ow.roofColor
                else if (rich) { val vf = rowVf[yy]; for (xx in 0 until W) px[yy * W + xx] = skyBil(sky, sw, skyH, colUf[xx], vf) } // smooth sky
                else { val base = rowV[yy] * sw; for (xx in 0 until W) px[yy * W + xx] = sky[base + colU[xx]] }
                continue
            }
            val rd = ch * H * vs / dr // ch = camera height (0.5 = standing; higher on the waterfall)
            val fog = 1.0 / (1 + rd * rd * fk)
            val ha = ((1.0 - 1.0 / (1 + rd * rd * ow.hazeK * Settings.fogScale)) * 256).toInt() // distance haze
            // far ground is sampled several times per pixel (the footprint of a pixel grows with distance), or flowers shimmer and crawl
            val taps = if (!rich || rd < 2.5) 1 else if (rd < 6.0) 2 else 4
            val bk = bake
            val lod = if (bk == null) 0.0 else ln(max(1.0, max(hypot(plX, plY) * (2.0 / W) * rd, hypot(dx, dy) * rd / dr) * TerrainBake.RES)) / ln(2.0)
            val fpx = plX * (2.0 / W) * rd * 0.3; val fpy = plY * (2.0 / W) * rd * 0.3; val qx = dx * rd / dr * 0.3; val qy = dy * rd / dr * 0.3
            for (xx in 0 until W) {
                val cx = camX[xx]
                val wx = x + (dx + plX * cx) * rd; val wy = y + (dy + plY * cx) * rd
                val ix = floor(wx).toInt(); val iy = floor(wy).toInt()
                var gc = 0
                if (bk != null && rd >= bakeFrom) { gc = if (rd < TerrainBake.RADIUS - 1) bk.sample(wx, wy, lod) else 0; if (gc == 0) gc = bk.coarse(wx, wy) } // ground baked on the CPU
                if (gc == 0) gc = when (taps) {
                    1 -> { val tx = ((wx - ix) * 64).toInt() and 63; val ty = ((wy - iy) * 64).toInt() and 63; val tb = ts.floor[ty * 64 + tx]; if (rich) ow.ground(wx, wy, ix, iy, tb) else ow.groundFar(wx, wy, ix, iy, tb) } // Low quality: the cheaper ground
                    2 -> avg(gSample(ow, ts, wx + fpx + qx, wy + fpy + qy), gSample(ow, ts, wx - fpx - qx, wy - fpy - qy))
                    else -> avg(avg(gSample(ow, ts, wx + fpx + qx, wy + fpy + qy), gSample(ow, ts, wx - fpx - qx, wy - fpy - qy)),
                                avg(gSample(ow, ts, wx + fpx - qx, wy + fpy - qy), gSample(ow, ts, wx - fpx + qx, wy - fpy + qy)))
                }
                val lit = mul(gc, lightAt(d, lp, wx, wy, t) * gl * fog * 0.95 * ow.dim(ix, iy), tn)
                px[yy * W + xx] = if (ha > 0) blend(lit, if (rich) hazeC[xx] else ow.haze, ha) else lit
            }
        }
    }

    private fun gSample(ow: OpenWorld, ts: TexSet, wx: Double, wy: Double): Int {
        val ix = floor(wx).toInt(); val iy = floor(wy).toInt()
        return ow.groundFar(wx, wy, ix, iy, ts.floor[(((wy - iy) * 64).toInt() and 63) * 64 + (((wx - ix) * 64).toInt() and 63)])
    }
    private fun avg(a: Int, b: Int) = (0xFF shl 24) or ((((a and 0xFEFEFE) + (b and 0xFEFEFE)) ushr 1) and 0xFFFFFF)
    /** Bilinear sample of the sky panorama (wraps around in azimuth). */
    private fun skyBil(sky: IntArray, sw: Int, sh: Int, uf: Double, vf: Double): Int {
        val u0 = floor(uf).toInt(); val fu = ((uf - u0) * 256).toInt(); val v0 = vf.toInt().coerceIn(0, sh - 2); val fv = ((vf - v0) * 256).toInt().coerceIn(0, 256)
        val ua = u0 and (sw - 1); val ub = (u0 + 1) and (sw - 1)
        return bil(sky[v0 * sw + ua], sky[v0 * sw + ub], sky[(v0 + 1) * sw + ua], sky[(v0 + 1) * sw + ub], fu, fv)
    }
    private fun bil(a: Int, b: Int, c: Int, d: Int, fu: Int, fv: Int): Int {
        val r0 = ((a shr 16) and 255) * (256 - fu) + ((b shr 16) and 255) * fu; val r1 = ((c shr 16) and 255) * (256 - fu) + ((d shr 16) and 255) * fu
        val g0 = ((a shr 8) and 255) * (256 - fu) + ((b shr 8) and 255) * fu; val g1 = ((c shr 8) and 255) * (256 - fu) + ((d shr 8) and 255) * fu
        val b0 = (a and 255) * (256 - fu) + (b and 255) * fu; val b1 = (c and 255) * (256 - fu) + (d and 255) * fu
        return pack((r0 * (256 - fv) + r1 * fv) shr 16, (g0 * (256 - fv) + g1 * fv) shr 16, (b0 * (256 - fv) + b1 * fv) shr 16)
    }
    /** Bilinear wall texel at continuous row `vv` (rows of all floors stacked), columns ua/ub with weight fu. Alpha 0xFE (glow) comes from the nearest texel. */
    private fun wallBil(ow: OpenWorld, tex: Array<IntArray>, style: Int, ht: Int, maxRow: Int, vv: Double, ua: Int, ub: Int, fu: Int): Int {
        val vc = vv.coerceIn(0.0, maxRow.toDouble()); val v0 = vc.toInt(); val v1 = min(maxRow, v0 + 1); val fv = ((vc - v0) * 256).toInt()
        val t0 = tex[ow.texIndex(style, v0 shr 6, ht)]; val t1 = if ((v1 shr 6) == (v0 shr 6)) t0 else tex[ow.texIndex(style, v1 shr 6, ht)]
        val r0 = (v0 and 63) * 64; val r1 = (v1 and 63) * 64
        val c00 = t0[r0 + ua]; val c10 = t0[r0 + ub]; val c01 = t1[r1 + ua]; val c11 = t1[r1 + ub]
        val nearest = if (fu < 128) (if (fv < 128) c00 else c01) else (if (fv < 128) c10 else c11)
        val o = bil(c00, c10, c01, c11, fu, fv)
        return if ((nearest ushr 24) == 0xFE) (o and 0xFFFFFF) or (0xFE shl 24) else o
    }

    /** One city column. The ray keeps going past low buildings so taller ones behind show above them; hits are drawn far to near. */
    private fun openCol(ow: OpenWorld, lv: Int, px: IntArray, xx: Int, lp: Lamps, x: Double, y: Double, rx: Double, ry: Double, hz: Int, vs: Double, ch: Double, fk: Double, gl: Double, t: Double, d: LevelDef) {
        var mapX = floor(x).toInt(); var mapY = floor(y).toInt()
        val ddx = abs(1 / rx); val ddy = abs(1 / ry)
        val stepX = if (rx < 0) -1 else 1; val stepY = if (ry < 0) -1 else 1
        var sdx = if (rx < 0) (x - mapX) * ddx else (mapX + 1 - x) * ddx
        var sdy = if (ry < 0) (y - mapY) * ddy else (mapY + 1 - y) * ddy
        var side = 0; var n = 0; var cnt = 0; var topBest = Int.MAX_VALUE
        while (n++ < 72) {
            if (sdx < sdy) { sdx += ddx; mapX += stepX; side = 0 } else { sdy += ddy; mapY += stepY; side = 1 }
            if (!isWall(lv, mapX, mapY)) continue
            val ht = ow.height(mapX, mapY)
            val pp = (if (side == 0) sdx - ddx else sdy - ddy).coerceAtLeast(0.05)
            val lh = (H * vs / pp).toInt().coerceAtLeast(1)
            val top = hz + (lh * ch).toInt() - lh * ht
            if (top < topBest) { lp.hmx[cnt] = mapX; lp.hmy[cnt] = mapY; lp.hsd[cnt] = side; lp.hht[cnt] = ht; lp.hpp[cnt] = pp; topBest = top; cnt++ }
            if (top <= 0 || cnt == 8) break
        }
        zb[xx] = if (cnt > 0) lp.hpp[0] else 72.0
        val tex = ow.tex; val tn = d.tint
        for (k in cnt - 1 downTo 0) {
            val mx = lp.hmx[k]; val my = lp.hmy[k]; val sd = lp.hsd[k]; val ht = lp.hht[k]; val pp = lp.hpp[k]
            val hx = x + pp * rx; val hy = y + pp * ry
            var tx = (((if (sd == 0) hy else hx).let { it - floor(it) }) * 64).toInt() and 63
            if ((sd == 0 && rx > 0) || (sd == 1 && ry < 0)) tx = 63 - tx
            // rich worlds light each face by the sun: faces turned towards it are bright, the others fall back to the sky light
            val sideF = if (!rich) (if (sd == 1) 0.82 else 1.0) else { val nx = if (sd == 0) (if (rx > 0) -1.0 else 1.0) else 0.0; val ny = if (sd == 1) (if (ry > 0) -1.0 else 1.0) else 0.0; 0.6 + 0.55 * max(0.0, nx * sunDx + ny * sunDy) }
            val fogF = 1.0 / (1 + pp * pp * fk)
            // the face is inside a dark building when the cell the ray came from is: no lamps, and the windows are dead too
            val dm = ow.dim(if (sd == 0) mx - (if (rx < 0) -1 else 1) else mx, if (sd == 0) my else my - (if (ry < 0) -1 else 1))
            val kk = (lightAt(d, lp, hx, hy, t) * gl * fogF * sideF * dm * 256).toInt().coerceIn(0, 640)
            val ke = if (dm < 1.0) kk else (256 * (0.45 + 0.55 * fogF) * sideF).toInt() // lit windows glow: they dim with distance but not with the lamps
            val kr = kk * tn[0]; val kg = kk * tn[1]; val kb = kk * tn[2]; val er = ke * tn[0]; val eg = ke * tn[1]; val eb = ke * tn[2]
            val ha = ((1.0 - 1.0 / (1 + pp * pp * ow.hazeK * Settings.fogScale)) * 256).toInt()
            val lh = (H * vs / pp).toInt().coerceAtLeast(1)
            val bottom = hz + (lh * ch).toInt(); val top = bottom - lh * ht
            val y0 = max(0, top); val y1 = min(H - 1, bottom)
            val step = 64.0 / lh; var tpos = (y0 - top) * step
            val style = ow.style(mx, my); val unst = unstable(lv, mx, my)
            if (overlayOnly) { /* the walls are drawn by the GPU from voxel meshes; only the wall distances (zb) are needed here */ } else if (rich) {
                val mirror = (sd == 0 && rx > 0) || (sd == 1 && ry < 0)
                val frac = (if (sd == 0) hy else hx).let { it - floor(it) }
                val uu = (if (mirror) 64.0 - frac * 64.0 else frac * 64.0) - 0.5; val u0 = floor(uu).toInt(); val fu = ((uu - u0) * 256).toInt(); val ua = u0 and 63; val ub = (u0 + 1) and 63
                val maxRow = ht * 64 - 1; val hzc = hazeC[xx]
                for (yy in y0..y1) {
                    val vv = tpos - 0.5; tpos += step
                    var c = wallBil(ow, tex, style, ht, maxRow, vv, ua, ub, fu)
                    if (step > 1.3) { val c2 = wallBil(ow, tex, style, ht, maxRow, vv + step * 0.5, ua, ub, fu); c = (c and (0xFF shl 24).inv().inv() and 0xFF000000.toInt()) or (avg(c, c2) and 0xFFFFFF) } // far walls: average two taps
                    val ao = 0.66 + 0.34 * min(1.0, (bottom - yy).toDouble() / lh * 4.5) // darker where the wall meets the ground
                    var o = if ((c ushr 24) == 0xFE) mul2(c, er, eg, eb) else mul2(c, (kr * ao).toInt(), (kg * ao).toInt(), (kb * ao).toInt())
                    if (unst) o = pack((((o shr 16) and 255) * 3) / 4, ((o shr 8) and 255) + 25, (o and 255) + 60)
                    px[yy * W + xx] = if (ha > 0) blend(o, hzc, ha) else o
                }
            } else
            for (yy in y0..y1) {
                val tp = tpos.toInt(); tpos += step
                val unit = tp shr 6 // floors counted from the roof line; the last one is the ground floor
                val ti = ow.texIndex(style, unit, ht)
                val tx2 = if (unst) (tx + (sin(t * 11 + yy * 0.25) * 4).toInt()) and 63 else tx
                val c = tex[ti][(tp and 63) * 64 + tx2]
                var o = if ((c ushr 24) == 0xFE) mul2(c, er, eg, eb) else mul2(c, kr, kg, kb)
                if (unst) o = pack((((o shr 16) and 255) * 3) / 4, ((o shr 8) and 255) + 25, (o and 255) + 60) // cold, wobbling = not solid
                px[yy * W + xx] = if (ha > 0) blend(o, ow.haze, ha) else o
            }
        }
    }
    private fun sc(r: Int, g: Int, b: Int, dim: Double) = pack((r * dim).toInt(), (g * dim).toInt(), (b * dim).toInt())

    private fun mul(c: Int, f: Double, tn: IntArray): Int {
        val k = (f * 256).toInt().coerceIn(0, 640)
        return pack((((c shr 16) and 255) * k * tn[0]) shr 16, (((c shr 8) and 255) * k * tn[1]) shr 16, ((c and 255) * k * tn[2]) shr 16)
    }

    /** Same as mul() with the per-colour multipliers (k * tint) worked out once per wall column. */
    private fun mul2(c: Int, kr: Int, kg: Int, kb: Int) = pack((((c shr 16) and 255) * kr) shr 16, (((c shr 8) and 255) * kg) shr 16, ((c and 255) * kb) shr 16)

    private fun flick(lv: Int, kx: Int, ky: Int, t: Double): Double {
        val v = h(kx, ky, 9 + lv * 13); val th = levelSpec(lv).flicker
        return when {
            v < th[0] * 0.4 -> if (sin(t * (6 + v * 20) + v * 50) > 0.5) 0.45 else 1.0 // broken: few, slow, shallow stutter
            v < th[1] -> 0.96 + 0.04 * sin(t * 40)                                    // humming (barely visible)
            v < th[2] -> 0.0                                                     // dead
            else -> 1.0
        }
    }

    /** Lamps near an entity stutter: more of them, and for longer, the closer it is. 1.0 = steady. */
    private fun spook(kx: Int, ky: Int, t: Double): Double {
        if (pres < 0.02 || h(kx, ky, 77) > pres * 1.3) return 1.0
        return if (sin(t * (16 + h(kx, ky, 78) * 30) + h(kx, ky, 79) * 20) > 0.7 - pres) 0.1 else 1.0
    }

    /** Light pooled around each ceiling panel (one every `period` cells). */
    private fun lightAt(d: LevelDef, lp: Lamps, wx: Double, wy: Double, t: Double): Double {
        val p = d.period
        val kx = floor((wx - d.lamp0) * d.ip + 0.5).toInt(); val ky = floor((wy - d.lamp0) * d.ip + 0.5).toInt()
        val ddx = wx - (kx * p + d.lamp0); val ddy = wy - (ky * p + d.lamp0)
        val fall = 1 + (ddx * ddx + ddy * ddy) * d.falloff
        val lamp = if (smoothLight) {
            // blend what the four surrounding lamps are doing, so dead lamps and blackouts fade instead of ending in a hard edge
            val gx = (wx - d.lamp0) * d.ip; val gy = (wy - d.lamp0) * d.ip
            val x0 = floor(gx).toInt(); val y0 = floor(gy).toInt()
            lp.around(spec, d, x0, y0, t, zonesOn)
            val l = lp.ql; val z = lp.qz
            if (lp.same) (d.ambient + l[0] / fall) * z[0] else {
                var bx = gx - x0; bx *= bx * (3 - 2 * bx); var by = gy - y0; by *= by * (3 - 2 * by)
                val top = l[0] + (l[1] - l[0]) * bx; val bottom = l[2] + (l[3] - l[2]) * bx
                val ztop = z[0] + (z[1] - z[0]) * bx; val zbottom = z[2] + (z[3] - z[2]) * bx
                (d.ambient + (top + (bottom - top) * by) / fall) * (ztop + (zbottom - ztop) * by)
            }
        } else (d.ambient + lp.at(d.id, kx, ky, t) / fall) * (if (zonesOn) lp.zone(spec, d, kx, ky) else 1.0)
        return if (lant > 0.0) lamp + lant / (1 + (sq(wx - lpx) + sq(wy - lpy)) * 0.35) else lamp
    }

    private fun put(px: IntArray, xx: Int, yy: Int, col: Int, a: Int) {
        if (xx < 0 || yy < 0 || xx >= W || yy >= H) return
        val d = px[yy * W + xx]
        px[yy * W + xx] = pack(
            ((((d shr 16) and 255) * (256 - a)) + (((col shr 16) and 255) * a)) shr 8,
            ((((d shr 8) and 255) * (256 - a)) + (((col shr 8) and 255) * a)) shr 8,
            (((d and 255) * (256 - a)) + ((col and 255) * a)) shr 8)
    }

    private fun rect(px: IntArray, x0: Int, y0: Int, w: Int, hh: Int, col: Int, a: Int) {
        for (yy in y0 until y0 + hh) for (xx in x0 until x0 + w) put(px, xx, yy, col, a)
    }

    /** The Frowner is a picture, and it glows: no dimming. */
    private fun face(u: Double, v: Double, mip: Int): Int {
        val size = HI_SIZE shr mip
        val tx = (((u + 1) / 2) * size).toInt().coerceIn(0, size - 1); val ty = (v * size).toInt().coerceIn(0, size - 1)
        val c = frownerFace.mip[mip][ty * size + tx]
        return if (c ushr 24 >= 128) c or (255 shl 24) else 0
    }

    /** Sprite shapes in (u,v) space; u in -1..1 across, v in 0..1 top to bottom. 0 = transparent. */
    private val IVLANIA_FLOWERS = arrayOf(intArrayOf(160, 112, 214), intArrayOf(214, 50, 80), intArrayOf(250, 210, 50), intArrayOf(250, 190, 205), intArrayOf(240, 90, 120), intArrayOf(250, 225, 60), intArrayOf(134, 86, 196), intArrayOf(96, 120, 232))
    private fun sprite(type: Int, u: Double, v: Double, dim: Double, fr: Boolean = false): Int { // fr = friendly (Explore): green eyes, soft glow
        val dark = pack((16 * dim).toInt(), (14 * dim).toInt(), (10 * dim).toInt())
        return when (type) {
            0, 3, 4, 7, 8, 9 -> { // player = tall dark figure with glowing eyes; type 3 (Skin-Stealer) copies it, minus the glow; type 4 (Faceling) has a pale head with misplaced features
                val inside = when {
                    v < 0.17 -> sq(u / 0.42) + sq((v - 0.09) / 0.085) < 1
                    v < 0.22 -> abs(u) < 0.18
                    v < 0.62 -> abs(u) < 0.8 - (v - 0.22) * 0.5
                    else -> abs(abs(u) - 0.35) < 0.22
                }
                if (!inside) 0
                else if (type == 4) { // Faceling: an ordinary person in a grey jacket, but the face is a blank, only a trace of eyes and mouth smudged into the skin
                    if (v < 0.17) {
                        val sm = exp(-(sq((abs(u) - 0.12) / 0.07) + sq((v - 0.075) / 0.02))) * 0.25 + exp(-(sq(u / 0.1) + sq((v - 0.135) / 0.012))) * 0.2
                        val f = 1.0 - 0.5 * sm
                        sc((226 * f).toInt(), (206 * f).toInt(), (190 * f).toInt(), dim)
                    } else if (v < 0.58) sc(62, 68, 90, dim) else sc(38, 40, 50, dim)
                }
                else if (type == 7) { // Jerry: ragged red robe, a round yellow face with a fixed smile
                    if (v < 0.17) { val eye = sq((abs(u) - 0.12) / 0.05) + sq((v - 0.07) / 0.03) < 1; val smile = abs(u) < 0.2 && abs(v - (0.11 + 0.05 * sq(u / 0.2))) < 0.012
                        if (eye || smile) sc(30, 20, 10, dim) else sc(240, 208, 60, dim) } else sc(120, 30, 30, dim)
                }
                else if (type == 9) { // The Warrior: plated armour, a helmet with a red plume, a gold belt
                    if (v < 0.17) { if (v < 0.07 && abs(u) < 0.3) sc(200, 40, 40, dim) else if (v in 0.09..0.11 && abs(u) < 0.25) sc(20, 20, 24, dim) else sc(150, 156, 168, dim) }
                    else if (v in 0.52..0.56) sc(200, 160, 50, dim) else if (v < 0.6) sc(120, 128, 142, dim) else sc(76, 80, 92, dim)
                }
                else if (type == 8) { if (v < 0.17) sc(18, 16, 20, dim) else sc(72, 72, 84, dim) } // Cultist: grey hooded robe, dark where the face should be
                else if (type == 0 && v in 0.075..0.10 && abs(abs(u) - 0.17) < 0.07) pack(255, 255, 225)
                else if (fr && type == 3 && v in 0.075..0.10 && abs(abs(u) - 0.17) < 0.07) pack(130, 255, 160) else dark
            }
            5 -> { // Deathmoth: a big pale moth, a skull-like mark on each wing
                val body = abs(u) < 0.1 && v in 0.15..0.85
                val wing = abs(u) in 0.1..0.95 && abs(v - 0.45) < 0.38 * (1 - (abs(u) - 0.1) / 0.9)
                val eye = sq((abs(u) - 0.5) / 0.16) + sq((v - 0.45) / 0.2) < 1
                when {
                    eye && sq((abs(u) - 0.5) / 0.07) + sq((v - 0.45) / 0.09) < 1 -> sc(240, 230, 200, dim)
                    eye -> sc(40, 30, 30, dim)
                    body -> sc(90, 80, 70, dim)
                    wing -> sc(176, 158, 134, dim)
                    v < 0.2 && abs(abs(u) - 0.2) < 0.04 -> sc(90, 80, 70, dim)
                    else -> 0
                }
            }
            6 -> { // Clump: a heap of fused bodies with a few pale faces in the mass
                val lump = sq(u / 0.8) + sq((v - 0.62) / 0.36) < 1 || sq((u + 0.45) / 0.4) + sq((v - 0.45) / 0.3) < 1 || sq((u - 0.5) / 0.42) + sq((v - 0.5) / 0.32) < 1 || sq((u - 0.05) / 0.35) + sq((v - 0.3) / 0.24) < 1
                if (!lump) 0 else {
                    val f = 0.7 + 0.5 * h((u * 30).toInt(), (v * 30).toInt(), 777)
                    val f1 = sq((u + 0.5) / 0.13) + sq((v - 0.5) / 0.11) < 1; val f2 = sq((u - 0.45) / 0.13) + sq((v - 0.42) / 0.11) < 1; val f3 = sq((u - 0.05) / 0.13) + sq((v - 0.28) / 0.11) < 1
                    if (f1 || f2 || f3) { val cu = if (f1) -0.5 else if (f2) 0.45 else 0.05; val cv = if (f1) 0.5 else if (f2) 0.42 else 0.28
                        if (abs(abs(u - cu) - 0.05) < 0.03 && abs(v - cv + 0.02) < 0.025) sc(20, 16, 16, dim) else sc(225, 200, 180, dim) }
                    else sc((130 * f).toInt(), (66 * f).toInt(), (60 * f).toInt(), dim)
                }
            }
            10 -> { // Tarantula: a hairy dark body, red eyes, eight long bent legs
                val au = abs(u)
                val body = sq(u / 0.32) + sq((v - 0.6) / 0.2) < 1; val head = sq(u / 0.14) + sq((v - 0.43) / 0.12) < 1
                var leg = false
                for (j in 0..3) { val v0 = 0.5 + 0.05 * j; val k1 = 0.62 + 0.09 * j; val kv = 0.28 + 0.08 * j
                    if (segd(au, v, 0.28, v0, k1, kv) < 0.03 || segd(au, v, k1, kv, 0.97, 0.92) < 0.03) leg = true }
                when { head && abs(au - 0.06) < 0.035 && abs(v - 0.42) < 0.03 -> pack(255, 40, 30); body || head -> sc(54, 38, 30, dim); leg -> sc(70, 50, 38, dim); else -> 0 }
            }
            S_LAMP -> if (v < 0.06 && abs(u) < 0.9) pack(255, 236, 170) else if (abs(u) < 0.18) sc(70, 72, 80, dim) else 0 // street lamp
            S_RATION -> { // ration: tin can
                if (abs(u) > 0.7 || v < 0.15) 0
                else if (v < 0.3 || v > 0.9) sc(196, 200, 204, dim)
                else if (v in 0.45..0.75) sc(236, 226, 190, dim) else sc(170, 60, 46, dim)
            }
            S_WATER -> { // almond water: bottle with cream label + subtle handle (matches the .bbmodel silhouette)
                val neck = abs(u) < 0.26 && v in 0.06..0.28
                val body = abs(u) < 0.68 && v in 0.28..0.98
                val handle = u in 0.45..0.82 && v in 0.38..0.72 && abs(u - 0.62) + abs(v - 0.55) * 0.6 < 0.28
                if (!neck && !body && !handle) 0
                else if (v < 0.12) sc(210, 170, 60, dim)                          // gold cap
                else if (handle) sc(140, 185, 215, dim)                            // darker handle
                else if (body && v in 0.50..0.80) {
                    if (abs(u) < 0.22 && v in 0.58..0.72) sc(150, 98, 52, dim)    // label text area
                    else sc(240, 226, 190, dim)                                    // cream label
                }
                else sc(170, 212, 238, dim)                                        // glass / liquid
            }
            in Hortus.IVLANIA..Hortus.IVLANIA + 7 -> { // Ivlania: a flower covers the whole head but the mouth and jaw; leaf-shaped sleeves hide the vine hands
                val fc = IVLANIA_FLOWERS[type - Hortus.IVLANIA]
                val dx = u / 0.5; val dy = (v - 0.10) / 0.105; val rr = hypot(dx, dy); val ang = atan2(dy, dx)
                if (v in 0.155..0.215 && abs(u) < 0.2 - (v - 0.155) * 1.2) { if (v in 0.178..0.19 && abs(u) < 0.1) sc(70, 50, 50, dim) else sc(176, 210, 130, dim) }       // mouth and jaw
                else if (v < 0.205 && rr < 1.0 + 0.12 * cos(8 * ang)) { if (rr < 0.22) sc(250, 214, 80, dim) else { val k = 0.85 + 0.3 * abs(cos(4 * ang)); sc((fc[0] * k).toInt(), (fc[1] * k).toInt(), (fc[2] * k).toInt(), dim) } }  // the flower
                else if (v in 0.2..0.24 && abs(u) < 0.14) sc(176, 210, 130, dim)
                else if (v in 0.24..0.62 && sq((abs(u) - 0.6) / 0.25) + sq((v - 0.42) / 0.17) < 1) { if (abs(abs(u) - 0.6) < 0.025) sc(60, 120, 60, dim) else sc(98, 170, 84, dim) } // leaf sleeves
                else if (v in 0.24..0.62 && abs(u) < 0.5 - (v - 0.24) * 0.25) { if (v in 0.44..0.47) sc(110, 150, 80, dim) else sc(232, 226, 196, dim) }                          // tunic and a belt of vine
                else if (v >= 0.62 && abs(abs(u) - 0.2) < 0.14) sc(96, 86, 54, dim) else 0
            }
            S_VINE -> { // glowing vine: a wavy stem with pairs of leaves and a pale bud at each tip
                val sway = 0.25 * sin(v * 9.0)
                var leaf = false; var bud = false
                for (k in 0..4) { val vk = 0.12 + 0.17 * k; val side = if (k % 2 == 0) 1.0 else -1.0; val cx = sway + side * 0.22
                    if (sq((u - cx) / 0.2) + sq((v - vk - 0.02) / 0.06) < 1) leaf = true
                    if (sq((u - cx - side * 0.16) / 0.05) + sq((v - vk - 0.02) / 0.03) < 1) bud = true }
                if (bud) pack(210, 255, 235) else if (abs(u - sway) < 0.07 + 0.03 * v) sc(60, 210, 130, dim) else if (leaf) sc(96, 255, 160, dim) else 0
            }
            S_GATE -> { // an arch covered in vines and flowers, with the garden's light showing through
                val au = abs(u)
                val outer = if (v < 0.35) au < sqrt(max(0.0, 1 - sq((0.35 - v) / 0.35))) else au < 1.0
                if (!outer) 0
                else if (v > 0.08 && (if (v < 0.4) au < 0.58 * sqrt(max(0.0, 1 - sq((0.4 - v) / 0.32))) else au < 0.58)) {
                    if (au < 0.12 && v > 0.7) pack(240, 230, 190) else if (au > 0.42 && v > 0.55) pack(120, 176, 90) else pack((255 - 45 * v).toInt(), (252 - 12 * v).toInt(), (220 - 50 * v).toInt())
                }
                else if (h((u * 16).toInt(), (v * 16).toInt(), 4141) < 0.07) { if (h((u * 16).toInt(), (v * 16).toInt(), 4142) < 0.5) sc(240, 120, 160, dim) else sc(250, 245, 235, dim) }
                else if (h((u * 16).toInt(), (v * 16).toInt(), 4143) < 0.38) sc(70 + (h((u * 16).toInt(), (v * 16).toInt(), 4144) * 50).toInt(), 150, 70, dim)
                else if (au in 0.64..0.72 && (v * 14).toInt() % 2 == 0) sc(238, 238, 228, dim)
                else sc(28, 48, 40, dim)
            }
            in S_FLOWER..S_FLOWER + 4 -> { // a flowering bush along the way out: the blossoms say where the path leads
                val fl = Garden.EXITS[type - S_FLOWER]
                if (sq(u / 0.95) + sq((v - 0.62) / 0.38) >= 1) 0
                else {
                    val cu = u * 6 + 6; val cv = v * 6; val iu = cu.toInt(); val iv = cv.toInt()
                    val dens = when (fl.shape) { 0 -> 0.35; 1 -> 0.65; else -> 0.45 }; val r2 = when (fl.shape) { 0 -> 0.04; 1 -> 0.015; else -> 0.025 }
                    val ddx = cu - iu - 0.5; val ddy = cv - iv - 0.5
                    if (h(iu, iv, 4600 + type) < dens && ddx * ddx + ddy * ddy < r2) { if (fl.shape == 2 && ddx * ddx + ddy * ddy < 0.008) sc(255, 255, 240, dim) else sc(fl.r, fl.g, fl.b, dim) }
                    else sc(40 + (h(iu, iv, 4601) * 40).toInt(), 120 + (h(iu, iv, 4602) * 50).toInt(), 50, dim)
                }
            }
            S_CUBE -> { // the glowing cube: a cube inside a cube, joined at the corners
                val w = (v - 0.5) * 2.0; var d = 9.0
                for (s in intArrayOf(-1, 1)) for (q in doubleArrayOf(0.8, 0.4)) { d = min(d, segd(u, w, -q, s * q, q, s * q)); d = min(d, segd(u, w, s * q, -q, s * q, q)) }
                for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) d = min(d, segd(u, w, sx * 0.4, sy * 0.4, sx * 0.8, sy * 0.8))
                if (d < 0.05) pack(170, 255, 90) else if (d < 0.12) sc(60, 170, 60, dim) else 0
            }
            1 -> { // Hound: low quadruped, red eye
                val body = sq((u - 0.1) / 0.7) + sq((v - 0.55) / 0.32) < 1
                val head = sq((u + 0.72) / 0.26) + sq((v - 0.38) / 0.22) < 1
                val legs = v > 0.78 && (abs(u - 0.65) < 0.09 || abs(u - 0.35) < 0.09 || abs(u + 0.25) < 0.09 || abs(u + 0.5) < 0.09)
                if (sq((u + 0.82) / 0.07) + sq((v - 0.33) / 0.07) < 1) (if (fr) pack(120, 255, 150) else pack(255, 50, 30)) else if (body || head || legs) dark else 0
            }
            else -> { // Smiler: floating dark face, glowing eyes and grin
                val yc = 0.47 + 0.06 * (1 - sq(u / 0.62))
                val glow = sq((abs(u) - 0.34) / 0.16) + sq((v - 0.34) / 0.03) < 1 || (abs(u) < 0.62 && abs(v - yc) < 0.022)
                if (glow) (if (fr) pack(190, 255, 200) else pack(255, 250, 215)) else if (sq(u / 0.88) + sq((v - 0.4) / 0.22) < 1) pack(26, 22, 20) else 0
            }
        }
    }

    /** Sprites to draw this frame, far to near: other players on this level, the level's entities, supplies, hallucinations. */
    private fun collectSprites(g: Game, t: Double, others: Collection<DoubleArray>, ow: OpenWorld?): ArrayList<DoubleArray> {
        val lv = g.level; val d = levelDef(lv); val x = g.x; val y = g.y
        val items = ArrayList<DoubleArray>()
        for (o in others) if (o.size > 2 && o[2].toInt() == lv) {
            // isolated levels hide other players, even right next to you (except inside the Manila Room)
            if (d.isolated && !(lv == 0 && Manila.inside(x, y) && Manila.inside(o[0], o[1]))) continue
            items.add(if (o.size > 4) doubleArrayOf(o[0], o[1], 0.0, 3.0, o[3], o[4]) else doubleArrayOf(o[0], o[1], 0.0)) // 3.0 = textured player model: [x, y, 0, 3, id, yaw]
        }
        ow?.extraSprites(x, y, items)
        for (e in g.entities) items.add(if (e.passive && isMonster(e.type)) doubleArrayOf(e.x, e.y, e.type.toDouble(), 2.0) else doubleArrayOf(e.x, e.y, (if (e.type == E_IVLANIA) Hortus.IVLANIA + Math.floorMod(System.identityHashCode(e), 8) else e.type).toDouble()))
        for (sp in g.supplies) items.add(doubleArrayOf(sp.x + 0.5, sp.y + 0.5, if (sp.type == 1) S_RATION.toDouble() else S_WATER.toDouble()))
        for (o in g.garden) items.add(doubleArrayOf(o.x + 0.5, o.y + 0.5, if (o.type == Garden.T_GATE) S_GATE.toDouble() else S_VINE.toDouble()))
        for (gh in g.ghosts) if (sin(t * 11 + gh.x * 3) > -0.4) items.add(doubleArrayOf(gh.x, gh.y, gh.type.toDouble(), 1.0)) // hallucinations flicker in and out
        items.sortByDescending { sq(it[0] - x) + sq(it[1] - y) }
        return items
    }

    /** Skin used for players whose own skin has not arrived (or is the default one). Platforms may replace it, e.g. with PlayerSkinAssets.load(...). */
    @Volatile var defaultSkin: SkinTexture = DefaultPlayerSkin.texture

    fun render(px: IntArray, g: Game, t: Double, others: Collection<DoubleArray>, hud: Boolean = true, skins: Map<Int, RemotePlayerSkin> = emptyMap()) {
        val lv = g.level; val d = levelDef(lv); val ts = texOf(lv); val tn = d.tint
        val x = g.x; val y = g.y; val a = g.a
        spec = levelSpec(lv); zonesOn = spec.zones; smoothLight = Settings.effectsOn() && spec.world == null; for (b in bands) b.zx = Int.MIN_VALUE
        frame++; lpx = x; lpy = y; lant = d.lantern; pres = g.presence
        val hz = horizon(g)
        val gl = if (sin(t * 2.7) * sin(t * 13.1) > 0.985) 0.75 else 1.0 // very rare, mild global flicker
        val dx = cos(a); val dy = sin(a)
        val pl = tan(Math.toRadians(Settings.fov / 2.0)); val vs = 0.66 / pl // camera plane length from FOV; vs keeps heights in proportion
        val plX = -dy * pl; val plY = dx * pl
        val fk = d.fogK * Settings.fogScale // Options > Fog scales every level's own fog

        // floor + ceiling (rows are split between threads)
        val ow = spec.world; val ch = g.camH
        if (ow != null) { // open sky: a sky instead of a ceiling needs the azimuth of every column and the elevation of every row above the horizon
            skyW = ow.skyW; skyH = ow.skyH
            val sn = ow.sun; rich = sn != null && Settings.filterOn()
            for (xx in 0 until W) { val u = (atan2(dy + plY * camX[xx], dx + plX * camX[xx]) / (2 * PI)) * skyW; colU[xx] = u.toInt() and (skyW - 1); colUf[xx] = ((u % skyW) + skyW) % skyW }
            for (yy in 0 until min(H, hz + 1)) { val e = (atan((hz - yy) / (H * vs)) / (PI / 2) * (skyH - 1)); rowV[yy] = e.toInt().coerceIn(0, skyH - 1); rowVf[yy] = e.coerceIn(0.0, skyH - 1.0) }
            if (rich && sn != null) {
                sunDx = cos(sn.azimuth); sunDy = sin(sn.azimuth); sunEl = sn.elevation
                // haze takes the colour of the sky at the horizon (so the far ground melts into it), warmed towards the sun
                val hy0 = (hz - 1).coerceIn(0, H - 1); val vf0 = if (hz - 1 in 0 until H) rowVf[hy0] else 0.0
                for (xx in 0 until W) {
                    val hs = blend(skyBil(ow.sky, skyW, skyH, colUf[xx], vf0), ow.haze, 40)
                    val ang = atan2(dy + plY * camX[xx], dx + plX * camX[xx]); val sd = max(0.0, cos(ang - sn.azimuth))
                    hazeC[xx] = blend(hs, sn.color, (sd * sd * sd * sd * 0.3 * 256).toInt().coerceIn(0, 256))
                }
            } else rich = false
            val bf = ow.bakeFrom
            if (bf != null && Settings.filterOn() && !overlayOnly) { bake = bakeFor(g.level, ow, ts, x, y).also { it.update(x, y) }; bakeFrom = bf } else bake = null // overlay only: the GPU has its own bake (meshBakeFor)
        }
        val smooth = Settings.filterOn(); val effects = Settings.effectsOn()
        val hi = if (ow == null) hiTexOf(lv) else null; val manila = if (ow == null && lv == 0) hiTexOf(MANILA_TEX) else hi
        if (ow == null && effects) scanWalls(lv, x, y)
        if (ow != null) {
            par(H) { b, r0, r1 -> if (!overlayOnly) openRows(ow, px, bands[b], r0, r1, hz, vs, ch, fk, gl, t, x, y, dx, dy, plX, plY, d, ts) }
            par(W) { b, c0, c1 ->
                val lp = bands[b]
                for (xx in c0 until c1) openCol(ow, lv, px, xx, lp, x, y, dx + plX * camX[xx], dy + plY * camX[xx], hz, vs, ch, fk, gl, t, d)
            }
        } else {
            val tex = hi!!
            val water = spec.water; val panels = spec.lamps
            par(W) { b, c0, c1 ->
                val lp = bands[b]
                for (xx in c0 until c1) {
                    val wall = walls[xx]; val cx = camX[xx]
                    castWall(lv, d, lp, x, y, dx + plX * cx, dy + plY * cx, pl, vs, fk, gl, t, tex.hasAlt, wall)
                    zb[xx] = wall.perp
                    solidFrom[xx] = ceil(hz - wall.lineH / 2).toInt(); solidTo[xx] = floor(hz + wall.lineH / 2).toInt()
                }
            }

            // floor and ceiling. The row `a` below the horizon and the row `a` above it look at the same map points, so they
            // are drawn together. Threads take a few rows at a time: rows near the horizon are mostly wall and cost little.
            val farthest = max(hz, H - 1 - hz)
            val next = java.util.concurrent.atomic.AtomicInteger(0)
            par(nt) { b, _, _ ->
                val lp = bands[b]
                while (true) {
                    val first = next.getAndAdd(8)
                    if (first > farthest) break
                    for (a in first..min(first + 7, farthest)) {
                        val above = hz - a; val below = hz + a
                        if (a == 0) { if (above in 0 until H) px.fill(pack(8, 6, 4), above * W, (above + 1) * W); continue }
                        val hasAbove = above in 0 until H; val hasBelow = below in 0 until H
                        if (!hasAbove && !hasBelow) continue
                        val rd = 0.5 * H * vs / a
                        val fog = 1.0 / (1 + rd * rd * fk)
                        // texels of the largest mip under one pixel: across the screen, and from this row to the next
                        val l16 = Shading.lod16((rd * 2 * pl / W * HI_SIZE) * (rd / a * HI_SIZE))
                        val bi = smooth && l16 == 0 // a mip that is not magnified needs no filtering
                        var cellX = Int.MIN_VALUE; var cellY = 0; var near = 0
                        for (xx in 0 until W) {
                            val ceiling = hasAbove && (above < solidFrom[xx] || above >= solidTo[xx])
                            val ground = hasBelow && (below < solidFrom[xx] || below >= solidTo[xx])
                            if (!ceiling && !ground) continue
                            val cx = camX[xx]
                            val wx = x + (dx + plX * cx) * rd; val wy = y + (dy + plY * cx) * rd
                            val ix = floor(wx).toInt(); val iy = floor(wy).toInt(); val u = wx - ix; val v = wy - iy
                            val inMan = lv == 0 && Manila.inside(wx, wy)
                            val mt = if (inMan) manila!! else tex
                            val light = if (inMan) 1.05 else lightAt(d, lp, wx, wy, t) * gl
                            if (effects && (ix != cellX || iy != cellY)) { cellX = ix; cellY = iy; near = nearWalls(ix, iy) }
                            if (ground) {
                                val l = if (effects) light * Shading.corner(near, u, v, 0.55) else light
                                val c = Shading.sample(mt.floor, u, v, Shading.level(l16, xx, below, smooth), bi, false)
                                val wet = if (water == 0) 1.0 else ripple(water, wx, wy, t)
                                px[below * W + xx] = mul(c, l * fog * 0.85 * wet, tn)
                            }
                            if (ceiling) {
                                val lamp = panels && Math.floorMod(ix, d.period) == 1 && Math.floorMod(iy, d.period) == 1 // a ceiling panel
                                var l = light
                                if (effects && !lamp) {
                                    l *= Shading.corner(near, u, v, 0.4)
                                    if (panels) l *= 1 + Shading.glow(wx - (floor((wx - 1.5) * d.ip + 0.5) * d.period + 1.5), wy - (floor((wy - 1.5) * d.ip + 0.5) * d.period + 1.5))
                                }
                                val c = Shading.sample(if (lamp) mt.panel else mt.ceil, u, v, Shading.level(l16, xx, above, smooth), bi, false)
                                px[above * W + xx] = mul(c, l * (if (lamp) max(fog, 0.6) else fog), tn)
                            }
                        }
                    }
                }
            }

            // textured walls (columns are split between threads)
            par(W) { _, c0, c1 ->
                for (xx in c0 until c1) {
                    val wall = walls[xx]
                    val paper = when (wall.set) { 0 -> tex.wall; 1 -> manila!!.wall; 2 -> tex.wallAlt; else -> tex.arrows[wall.set - 3] }
                    val lineH = wall.lineH; val top = hz - lineH / 2; val bottom = hz + lineH / 2; val perRow = 1 / lineH
                    val bi = smooth && wall.l16 == 0 // a mip that is not magnified needs no filtering
                    val k = (wall.br * 256).toInt().coerceIn(0, 640); val kr = k * tn[0]; val kg = k * tn[1]; val kb = k * tn[2]
                    for (yy in max(0, floor(top).toInt())..min(H - 1, ceil(bottom).toInt() - 1)) {
                        var cover = 256 // how much of the pixel the wall fills, for the two at its edges
                        if (yy < top || yy + 1 > bottom) {
                            cover = ((min(yy + 1.0, bottom) - max(yy.toDouble(), top)) * 256).toInt().coerceIn(0, 256)
                            if (!effects) cover = if (cover >= 128) 256 else 0
                            if (cover == 0) continue
                        }
                        val v = ((yy + 0.5 - top) * perRow).coerceIn(0.0, 0.999999)
                        val level = Shading.level(wall.l16, xx, yy, smooth)
                        val shade = if (effects) wallShade[(v * 256).toInt()] else 256
                        var c = if (wall.unstable) { // cold, wobbling texture = not solid
                            val u = wall.u + (sin(t * 11 + yy * 0.25) * 4).toInt() / 64.0 // stepped on purpose: a jagged tear
                            val streak = 1 + 0.16 * (h(yy shr 2, (t * 12).toInt(), 5151) - 0.5) // flickering rows: a clean wallpaper still tears
                            val c0v = mul(Shading.sample(paper, u - floor(u), v, level, bi, true), wall.br * (0.85 + 0.3 * sin(t * 7 + xx * 0.1)) * streak * shade / 256, tn)
                            pack((((c0v shr 16) and 255) * 3) / 4, ((c0v shr 8) and 255) + 25, (c0v and 255) + 60)
                        } else mul2(Shading.sample(paper, wall.u, v, level, bi, true), (kr * shade) shr 8, (kg * shade) shr 8, (kb * shade) shr 8)
                        if (cover < 256) c = Shading.mix(px[yy * W + xx], c, cover) or (0xFF shl 24)
                        px[yy * W + xx] = c
                    }
                }
            }
        }

        // sprites: other players on this level + this level's entities, far to near
        val items = collectSprites(g, t, others, ow)
        for (o in items) {
            val rx = o[0] - x; val ry = o[1] - y; val type = o[2].toInt()
            val inv = 1.0 / (plX * dy - dx * plY)
            val tx = inv * (dy * rx - dx * ry); val ty = inv * (-plY * rx + plX * ry)
            if (ty <= 0.2) continue
            val sx = (W / 2 * (1 + tx / ty)).toInt(); val full = H * vs / ty
            if (type == 0 && o.size > 5 && o[3] == 3.0) { // another player: textured block model, feet on the floor, hidden behind walls by the z-buffer
                val tex = skins[o[4].toInt()]?.texture ?: defaultSkin
                PlayerSkinRenderer.draw(px, W, H, zb, tex, o[0], o[1], o[5], x, y, a, Math.toRadians(Settings.fov.toDouble()),
                    hz + (full * ch).toInt(), 0.9, { dd -> 0.55 + 0.45 / (1 + dd * 0.3) }, verticalScale = H * vs / (W / (2.0 * pl)))
                continue
            }
            // Almond Water: prefer the real Blockbench mesh when available (Canvas / software path)
            if (type == S_WATER) {
                val mdl = AlmondWaterModel.get(assetReader)
                if (mdl != null) {
                    BbModelRenderer.draw(
                        px, W, H, zb, mdl,
                        o[0], o[1], x, y, a, plX, plY,
                        worldHeight = 0.30,
                        light = { dd -> 0.55 + 0.45 / (1 + dd * 0.3) },
                        horizon = hz.toDouble(), eye = ch, verticalFocal = H * vs   // the raycaster's own floor: the bottle stands on it at every distance
                    )
                    continue
                }
            }
            val hk = when (type) { 1 -> 0.6; 5 -> 0.3; 6 -> 0.85; 7 -> 0.95; 9 -> 1.05; 10 -> 0.3; S_RATION -> 0.2; S_WATER -> 0.26; S_LAMP -> 1.7; S_VINE -> 0.95; S_GATE -> 1.0; S_CUBE -> 0.6; E_FROWNER -> 0.55; in S_FLOWER..S_FLOWER + 4 -> 0.5; else -> 0.9 }
            val wk = when (type) { 1 -> 1.7; 2 -> 0.5; 5 -> 1.6; 6 -> 1.25; 7 -> 0.45; 9 -> 0.55; 10 -> 2.0; S_RATION -> 0.9; S_WATER -> 0.55; S_LAMP -> 0.25; S_VINE -> 0.5; S_GATE -> 0.8; S_CUBE -> 1.0; E_FROWNER -> 1.0; in S_FLOWER..S_FLOWER + 4 -> 1.1; else -> 0.42 }
            val sh = (full * hk).toInt().coerceAtLeast(2)
            val sw = (sh * wk).toInt().coerceAtLeast(2)
            val bottom = hz + (full * ch).toInt() - (when (type) { E_DEATHMOTH -> (full * 0.3).toInt(); S_CUBE -> (full * 0.6).toInt(); E_FROWNER -> (full * 0.25).toInt(); else -> 0 }); val top = bottom - sh // moths and the cube float
            val dim = (0.55 + 0.45 / (1 + ty * 0.3)).let { if (type in 20..49) max(0.85, it) else if (o.size > 3 && o[3] == 1.0) it * 0.6 else it } // supplies stay easy to spot; ghosts are dim
            for (col in max(0, sx - sw / 2)..min(W - 1, sx + sw / 2)) {
                if (ty >= zb[col]) continue
                val u = (col - sx) / (sw / 2.0)
                for (row in max(0, top)..min(H - 1, bottom)) {
                    val v = (row - top).toDouble() / sh
                    val c = if (type == E_FROWNER) face(u, v, spriteMip(sh)) else sprite(type, u, v, dim, o.size > 3 && o[3] == 2.0)
                    if (c != 0) px[row * W + col] = c
                }
            }
        }

        if (rich && ow != null && Settings.atmosphereOn()) { // light shafts (screen-space, towards the sun) and drifting pollen
            val sn = ow.sun!!; val facing = dx * sunDx + dy * sunDy
            val fk2 = ((facing + 0.15) / 1.15).coerceIn(0.0, 1.0)
            if (fk2 > 0.02 && !overlayOnly) {
                val th = atan2(dx * sunDy - dy * sunDx, dx * sunDx + dy * sunDy).coerceIn(-1.45, 1.45)
                val sxp = (tan(th) / pl + 1) * W / 2; val syp = hz - tan(sunEl) * H * vs
                val sky = ow.sky; val sw = skyW; val sh = skyH
                atmo.prepare(px, hz, sxp, syp, sn.shafts * fk2 * fk2, sn.color) { xx, yy -> skyBil(sky, sw, sh, colUf[xx], rowVf[yy]) }
                par(H) { _, r0, r1 -> atmo.blendRows(px, r0, r1) }
            }
            if (sn.dust > 0.0) atmo.dust(px, zb, x, y, dx, dy, pl, hz, vs, ch, t, facing, sn.color, sn.dust, overlayOnly)
        }

        if (overlayOnly) { if (hud) drawHud(px, g, others); return } // the GPU applies the post effects itself

        // post: vignette, film grain, danger pulse, death fade (rows are split between threads, each with its own grain stream)
        val dgr = max(g.danger * g.danger * (0.5 + 0.5 * sin(t * (5 + 9 * g.danger))), g.halluc * 0.3 * (0.5 + 0.5 * sin(t * 1.9))) // danger pulse; hallucinations breathe red
        val rk = (dgr * 180).toInt()
        val fadeI = ((if (g.dead) (1 - g.deadT / 1.2).coerceIn(0.0, 1.0) else 1.0) * 256).toInt()
        val wash = ((g.noclip * g.noclip * 150) + g.flash * 255).toInt()
        val amp = 1 + (g.near * 2).toInt()
        val seed = grain
        par(H) { b, r0, r1 ->
            var s = seed xor (b * -1640531535)
            if (rk == 0 && wash == 0) for (i in r0 * W until r1 * W) { // usual case: no red pulse, no flash
                val c = px[i]; val v = (vig[i] * fadeI) shr 8
                s = s * 1664525 + 1013904223
                val nz = (((s ushr 28) and 15) - 8) * amp
                px[i] = pack((((c shr 16) and 255) * v shr 8) + nz, (((c shr 8) and 255) * v shr 8) + nz, ((c and 255) * v shr 8) + nz)
            } else for (i in r0 * W until r1 * W) {
                val c = px[i]; val v = (vig[i] * fadeI) shr 8
                s = s * 1664525 + 1013904223
                val nz = (((s ushr 28) and 15) - 8) * amp
                val red = ((256 - vig[i]) * rk) shr 8
                px[i] = pack((((c shr 16) and 255) * v shr 8) + nz + red + wash, (((c shr 8) and 255) * v shr 8) + nz + wash, ((c and 255) * v shr 8) + nz + wash)
            }
        }
        grain = seed * 1664525 + 1013904223
        val gk = max(g.noclip, g.near * 0.3) // reality tears while noclipping, and faintly when a not-quite-solid wall is near
        if (gk > 0.02) {
            var q = grain
            repeat((gk * 50).toInt() + 1) {
                q = q * 1664525 + 1013904223; val row = ((q ushr 8) and 0xFFFF) % H
                q = q * 1664525 + 1013904223; val sh = ((((q ushr 8) and 0xFF) - 128) * gk * 0.35 * ps).toInt()
                if (sh != 0) {
                    val base = row * W; val tmp = px.copyOfRange(base, base + W)
                    for (i in 0 until W) px[base + (((i + sh) % W) + W) % W] = tmp[i]
                }
            }
        }

        if (g.halluc > 0.04) { // hallucination: the picture sways from side to side
            val amp = g.halluc * 5.0 * ps
            for (row in 0 until H) {
                val sh = (sin(row * 0.11 + t * 2.3) * amp + sin(row * 0.047 - t * 1.1) * amp * 0.6).toInt()
                if (sh == 0) continue
                val base = row * W; System.arraycopy(px, base, rowTmp, 0, W)
                if (sh > 0) { System.arraycopy(rowTmp, 0, px, base + sh, W - sh); System.arraycopy(rowTmp, W - sh, px, base, sh) }
                else { val k = -sh; System.arraycopy(rowTmp, k, px, base, W - k); System.arraycopy(rowTmp, 0, px, base + W - k, k) }
            }
        }

        if (hud) drawHud(px, g, others)
    }

    /**
     * GPU path. Works out what a shader cannot do cheaply (the wall DDA, lamp flicker, the sprite list, the numbers of the
     * post effects, the HUD shapes) and writes it to `out`; app/src/main/cpp/shaders/scene.glsl draws the pixels.
     * It mirrors render() on purpose (render() stays the reference: tools/scene-test compares the two).
     * false = this level is an open world (city, island, graveyard): its ground and buildings are code, not data, so
     * those still need render() and an uploaded frame.
     */
    fun buildScene(g: Game, t: Double, others: Collection<DoubleArray>, hud: Boolean, out: SceneData): Boolean {
        val lv = g.level; val sp = levelSpec(lv)
        if (sp.world != null) return false
        val d = sp.def; val tn = d.tint
        val x = g.x; val y = g.y; val a = g.a
        spec = sp; zonesOn = sp.zones; smoothLight = Settings.effectsOn(); for (b in bands) b.zx = Int.MIN_VALUE
        frame++; lpx = x; lpy = y; lant = d.lantern; pres = g.presence
        val hz = horizon(g)
        val gl = if (sin(t * 2.7) * sin(t * 13.1) > 0.985) 0.75 else 1.0
        val dx = cos(a); val dy = sin(a)
        val pl = tan(Math.toRadians(Settings.fov / 2.0)); val vs = 0.66 / pl
        val plX = -dy * pl; val plY = dx * pl
        val fk = d.fogK * Settings.fogScale
        out.useTextures(lv)

        // lamp brightness (flicker, stutter near entities, blackout zone) for the lamps around the player
        val kx0 = floor((x - d.lamp0) * d.ip + 0.5).toInt() - Scene.LR
        val ky0 = floor((y - d.lamp0) * d.ip + 0.5).toInt() - Scene.LR
        val l0 = bands[0]
        for (j in 0 until Scene.LW) for (i in 0 until Scene.LW)
            out.put(Scene.LMP + j * Scene.LW + i, l0.at(lv, kx0 + i, ky0 + j, t), if (zonesOn) l0.zone(sp, d, kx0 + i, ky0 + j) else 1.0, 0.0, 0.0)

        // wall hit of every column (same DDA as render())
        val hasAlt = hiTexOf(lv).hasAlt
        par(W) { b, c0, c1 ->
            val lp = bands[b]; val wall = Wall()
            for (xx in c0 until c1) {
                val cx = camX[xx]
                castWall(lv, d, lp, x, y, dx + plX * cx, dy + plY * cx, pl, vs, fk, gl, t, hasAlt, wall)
                val k = (wall.br * 256).toInt().coerceIn(0, 640)
                val o = Scene.COL + xx * 3
                out.put(o, wall.perp, wall.lineH, hz - wall.lineH / 2, wall.u)
                out.put(o + 1, (k * tn[0]).toDouble(), (k * tn[1]).toDouble(), (k * tn[2]).toDouble(), wall.br)
                out.put(o + 2, if (wall.unstable) 1.0 else 0.0, wall.set.toDouble(), wall.l16.toDouble(), 0.0)
            }
        }
        if (Settings.effectsOn()) {
            scanWalls(lv, x, y)
            for ((j, row) in wallBits.withIndex())
                out.put(Scene.WIN + j, (row and 0xFFFFFF).toDouble(), ((row shr 24) and 0xFFFFFF).toDouble(), (row shr 48).toDouble(), 0.0)
        }

        // sprites, far to near (the shader draws them in this order)
        val boxes = ArrayList<DoubleArray>()
        val inv = 1.0 / (plX * dy - dx * plY)
        for (o in collectSprites(g, t, others, null)) {
            val rx = o[0] - x; val ry = o[1] - y; val type = o[2].toInt()
            val tx = inv * (dy * rx - dx * ry); val ty = inv * (-plY * rx + plX * ry)
            if (ty <= 0.2) continue
            val sx = (W / 2 * (1 + tx / ty)).toInt(); val full = H * vs / ty
            val hk = when (type) { 1 -> 0.6; 5 -> 0.3; 6 -> 0.85; 7 -> 0.95; 9 -> 1.05; 10 -> 0.3; S_RATION -> 0.2; S_WATER -> 0.26; S_LAMP -> 1.7; S_VINE -> 0.95; S_GATE -> 1.0; S_CUBE -> 0.6; E_FROWNER -> 0.55; in S_FLOWER..S_FLOWER + 4 -> 0.5; else -> 0.9 }
            val wk = when (type) { 1 -> 1.7; 2 -> 0.5; 5 -> 1.6; 6 -> 1.25; 7 -> 0.45; 9 -> 0.55; 10 -> 2.0; S_RATION -> 0.9; S_WATER -> 0.55; S_LAMP -> 0.25; S_VINE -> 0.5; S_GATE -> 0.8; S_CUBE -> 1.0; E_FROWNER -> 1.0; in S_FLOWER..S_FLOWER + 4 -> 1.1; else -> 0.42 }
            val sh = (full * hk).toInt().coerceAtLeast(2)
            val sw = (sh * wk).toInt().coerceAtLeast(2)
            val bottom = hz + (full * g.camH).toInt() - (when (type) { E_DEATHMOTH -> (full * 0.3).toInt(); S_CUBE -> (full * 0.6).toInt(); E_FROWNER -> (full * 0.25).toInt(); else -> 0 }); val top = bottom - sh // moths and the cube float
            val dim = (0.55 + 0.45 / (1 + ty * 0.3)).let { if (type in 20..49) max(0.85, it) else if (o.size > 3 && o[3] == 1.0) it * 0.6 else it }
            boxes.add(doubleArrayOf(sx.toDouble(), sw.toDouble(), top.toDouble(), sh.toDouble(), type.toDouble(), dim, if (o.size > 3 && o[3] == 2.0) 1.0 else 0.0, ty))
        }
        val ns = min(boxes.size, Settings.maxSprites()); val first = boxes.size - ns // too many: the farthest ones are dropped
        for (i in 0 until ns) {
            val bx = boxes[first + i]
            out.put(Scene.SPR + i * 2, bx[0], bx[1], bx[2], bx[3]); out.put(Scene.SPR + i * 2 + 1, bx[4], bx[5], bx[6], bx[7])
        }

        // post effects (numbers as in render())
        val dgr = max(g.danger * g.danger * (0.5 + 0.5 * sin(t * (5 + 9 * g.danger))), g.halluc * 0.3 * (0.5 + 0.5 * sin(t * 1.9)))
        val rk = (dgr * 180).toInt()
        val fadeI = ((if (g.dead) (1 - g.deadT / 1.2).coerceIn(0.0, 1.0) else 1.0) * 256).toInt()
        val wash = ((g.noclip * g.noclip * 150) + g.flash * 255).toInt()
        // Low quality: no film grain (amp stays 0 → shader skips hash); Medium/High keep near-entity grain.
        val amp = if (Settings.grainOn()) 1 + (g.near * 2).toInt() else 0
        val seed = grain
        grain = seed * 1664525 + 1013904223
        var ng = 0
        val gk = max(g.noclip, g.near * 0.3)
        val maxGli = Settings.maxGlitch()
        if (gk > 0.02 && maxGli > 0) {
            var q = grain
            repeat((gk * 50).toInt() + 1) {
                q = q * 1664525 + 1013904223; val row = ((q ushr 8) and 0xFFFF) % H
                q = q * 1664525 + 1013904223; val sh = ((((q ushr 8) and 0xFF) - 128) * gk * 0.35 * ps).toInt()
                if (sh != 0 && ng < maxGli) out.put(Scene.GLI + ng++, row.toDouble(), sh.toDouble(), 0.0, 0.0)
            }
        }

        // HUD shapes: a list of rectangles blended in order, plus the minimap's wall bits
        var nh = 0
        fun hr(x0: Int, y0: Int, w: Int, h: Int, r: Int, gr: Int, b: Int, al: Int) {
            if (nh >= Scene.MAX_HUD) return
            out.put(Scene.HUD + nh * 2, x0.toDouble(), y0.toDouble(), (x0 + w).toDouble(), (y0 + h).toDouble())
            out.put(Scene.HUD + nh * 2 + 1, r.toDouble(), gr.toDouble(), b.toDouble(), al.toDouble()); nh++
        }
        if (hud && g.showMap && !d.isolated) {
            val R = 8; val cs = u(3); val size = (2 * R + 1) * cs
            val ox = W - size - u(8); val oy = u(8)
            val fx = floor(g.x).toInt(); val fy = floor(g.y).toInt()
            hr(ox - u(2), oy - u(2), size + u(4), size + u(4), 0, 0, 0, 150)
            for (cy in -R..R) {
                var bits = 0
                for (cx in -R..R) if (isWall(lv, fx + cx, fy + cy)) bits = bits or (1 shl (cx + R))
                out.put(Scene.MAP + cy + R, bits.toDouble(), 0.0, 0.0, 0.0)
            }
            if (nh < Scene.MAX_HUD) { // the wall layer: B.x = -1 marks it; A = (origin x, origin y, cell size, 0), B.yzw = accent colour, alpha is 210
                out.put(Scene.HUD + nh * 2, ox.toDouble(), oy.toDouble(), cs.toDouble(), 0.0)
                out.put(Scene.HUD + nh * 2 + 1, -1.0, ((d.accent shr 16) and 255).toDouble(), ((d.accent shr 8) and 255).toDouble(), (d.accent and 255).toDouble()); nh++
            }
            for (o in others) if (o.size > 2 && o[2].toInt() == lv && abs(o[0] - g.x) < R && abs(o[1] - g.y) < R)
                hr(ox + ((o[0] - fx + R) * cs).toInt() - u(1), oy + ((o[1] - fy + R) * cs).toInt() - u(1), u(3), u(3), 230, 60, 40, 256)
            val pxx = ox + ((g.x - fx + R) * cs).toInt(); val pyy = oy + ((g.y - fy + R) * cs).toInt()
            for (k in 2..6) hr(pxx + (cos(g.a) * k * ps).toInt(), pyy + (sin(g.a) * k * ps).toInt(), u(1), u(1), 255, 255, 255, 200)
            hr(pxx - u(1), pyy - u(1), u(3), u(3), 255, 255, 255, 256)
        }
        if (hud && g.stamina < 0.999) {
            val bw = u(90); val bx = (W - bw) / 2; val by = H - u(16)
            hr(bx - u(2), by - u(2), bw + u(4), u(8), 0, 0, 0, 150)
            if (g.exhausted) hr(bx, by, (bw * g.stamina).toInt(), u(4), 210, 60, 40, 240) else hr(bx, by, (bw * g.stamina).toInt(), u(4), 240, 225, 140, 240)
        }

        // header
        out.put(0, x, y, dx, dy)
        out.put(1, plX, plY, hz.toDouble(), vs)
        out.put(2, fk, gl, t, ps)
        out.put(3, d.period.toDouble(), d.lamp0, d.ip, d.ambient)
        out.put(4, d.falloff, d.lantern, x, y)
        out.put(5, tn[0].toDouble(), tn[1].toDouble(), tn[2].toDouble(), if (zonesOn) 1.0 else 0.0)
        out.put(6, W.toDouble(), H.toDouble(), kx0.toDouble(), ky0.toDouble())
        out.put(7, levelSpec(lv).water.toDouble(), if (lv == 0) 1.0 else 0.0, Manila.CX.toDouble(), Manila.CY.toDouble())
        out.put(8, rk.toDouble(), fadeI.toDouble(), wash.toDouble(), amp.toDouble())
        // D(9).w = quality tier (0 Low / 1 Med / 2 High) for shader early-outs
        out.put(9, ((seed ushr 8) and 0xFFFF).toDouble(), (worldSeed and 0xFFFF).toDouble(), (worldSeed ushr 16).toDouble(), Settings.quality.toDouble())
        out.put(11, if (levelSpec(lv).lamps) 1.0 else 0.0, 0.0, 0.0, 0.0)
        out.put(10, if (g.halluc > 0.04) g.halluc else 0.0, ng.toDouble(), ns.toDouble(), nh.toDouble())
        out.put(Scene.CELL, floor(x), floor(y), x - floor(x), y - floor(y))
        out.dataSerial++
        return true
    }

    // ---------- shape-only HUD (text is drawn by each platform) ----------
    private fun drawHud(px: IntArray, g: Game, others: Collection<DoubleArray>) {
        if (g.showMap && !levelDef(g.level).isolated) { // no maps on isolated levels
            val R = 8; val cs = u(3); val size = (2 * R + 1) * cs
            val ox = W - size - u(8); val oy = u(8)
            val fx = floor(g.x).toInt(); val fy = floor(g.y).toInt()
            rect(px, ox - u(2), oy - u(2), size + u(4), size + u(4), pack(0, 0, 0), 150)
            val ac = levelDef(g.level).accent
            for (cy in -R..R) for (cx in -R..R)
                if (isWall(g.level, fx + cx, fy + cy)) rect(px, ox + (cx + R) * cs, oy + (cy + R) * cs, cs, cs, pack((ac shr 16) and 255, (ac shr 8) and 255, ac and 255), 210)
            for (o in others) if (o.size > 2 && o[2].toInt() == g.level && abs(o[0] - g.x) < R && abs(o[1] - g.y) < R)
                rect(px, ox + ((o[0] - fx + R) * cs).toInt() - u(1), oy + ((o[1] - fy + R) * cs).toInt() - u(1), u(3), u(3), pack(230, 60, 40), 256)
            val pxx = ox + ((g.x - fx + R) * cs).toInt(); val pyy = oy + ((g.y - fy + R) * cs).toInt()
            for (k in 2..6) rect(px, pxx + (cos(g.a) * k * ps).toInt(), pyy + (sin(g.a) * k * ps).toInt(), u(1), u(1), pack(255, 255, 255), 200)
            rect(px, pxx - u(1), pyy - u(1), u(3), u(3), pack(255, 255, 255), 256)
        }
        if (g.stamina < 0.999) {
            val bw = u(90); val bx = (W - bw) / 2; val by = H - u(16)
            rect(px, bx - u(2), by - u(2), bw + u(4), u(8), pack(0, 0, 0), 150)
            rect(px, bx, by, (bw * g.stamina).toInt(), u(4), if (g.exhausted) pack(210, 60, 40) else pack(240, 225, 140), 240)
        }
    }
}
