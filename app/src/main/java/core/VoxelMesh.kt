package com.backrooms.game
// VoxelMesh.kt - open worlds as voxel chunk meshes, for the GPU.
//
// The CPU generates the terrain: the world is cut into chunks of CHUNK x CHUNK cells and each chunk is turned (on a worker thread) into a mesh
// of the wall faces that can be seen: a face is kept only when the cell next to it is lower, one quad per floor, textured with the atlas layer
// the level picks for that floor, with the sun light and the darkening at the foot of the wall baked into the vertices. The GPU only rasterizes
// the meshes (depth buffer, mipmapped atlas, fog in the fragment shader). The ground is not meshed: it is the baked TerrainBake tiles.
// Pure Kotlin/JVM, shared by desktop (tests) and Android.
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.*

/** One chunk: [verts] holds `count` vertices of [VoxelMesh.STRIDE] floats: x y z (world, z up), u v, atlas layer, shade (light x ambient occlusion). */
class ChunkMesh(val cx: Int, val cy: Int, val version: Int, val verts: FloatArray, val count: Int)

object VoxelMesh {
    const val CHUNK = 16
    const val STRIDE = 7

    /** Builds one chunk. Mirrors what the CPU raycaster draws: wall cells are isWall(), floors come from OpenWorld.height / style / texIndex. */
    /** [detail] 1 (High) or 0 (Medium) changes only how many facets a plant is made of, never which plants there are or where: that is the seed's alone. */
    fun build(ow: OpenWorld, lv: Int, cx: Int, cy: Int, version: Int, sunX: Double, sunY: Double, rich: Boolean, detail: Int = 1): ChunkMesh {
        var out = FloatArray(6 * STRIDE * 256); var n = 0
        fun quad(x0: Double, y0: Double, x1: Double, y1: Double, z0: Double, z1: Double, uA: Double, uB: Double, layer: Int, shade: Double, ht: Int) {
            if (n + 6 > out.size / STRIDE) out = out.copyOf(out.size * 2)
            // corners: bottom-left (x0,y0,z0), bottom-right (x1,y1,z0), top-right (x1,y1,z1), top-left (x0,y0,z1); u runs uA -> uB, v 1 (bottom) -> 0 (top)
            fun ao(z: Double) = if (!rich) 1.0 else (0.66 + 0.34 * min(1.0, z / ht * 4.5)) // the raycaster darkens the wall foot only in rich (sun) worlds
            fun v(i: Int, x: Double, y: Double, z: Double, u: Double, vv: Double) {
                val o = (n + i) * STRIDE; out[o] = x.toFloat(); out[o + 1] = y.toFloat(); out[o + 2] = z.toFloat(); out[o + 3] = u.toFloat(); out[o + 4] = vv.toFloat()
                out[o + 5] = layer.toFloat(); out[o + 6] = (shade * ao(z)).toFloat()
            }
            v(0, x0, y0, z0, uA, 1.0); v(1, x1, y1, z0, uB, 1.0); v(2, x1, y1, z1, uB, 0.0)
            v(3, x0, y0, z0, uA, 1.0); v(4, x1, y1, z1, uB, 0.0); v(5, x0, y0, z1, uA, 0.0)
            n += 6
        }
        // ---- trees: a square trunk and a crown of rings (round) or cone tiers (conical), smooth-shaded: dark under and inside the crown, light on top and towards the sun ----
        fun vert(x: Double, y: Double, z: Double, u: Double, v: Double, layer: Int, shade: Double) {
            if (n + 1 > out.size / STRIDE) out = out.copyOf(out.size * 2)
            val o = n * STRIDE; out[o] = x.toFloat(); out[o + 1] = y.toFloat(); out[o + 2] = z.toFloat(); out[o + 3] = u.toFloat(); out[o + 4] = v.toFloat(); out[o + 5] = layer.toFloat(); out[o + 6] = shade.toFloat(); n++
        }
        fun lit(nx: Double, ny: Double, nz: Double, t: Double): Double { // normal (any length), t = 0 at the underside of the crown .. 1 at its top
            val l = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6); val sun = if (rich) 0.6 + 0.55 * max(0.0, (nx * sunX + ny * sunY) / l) else 1.0
            return sun * (0.86 + 0.14 * nz / l) * (0.68 + 0.32 * t)
        }
        /** A square trunk of half width [w] up to [top]: 4 faces, one quad per floor. */
        fun trunk(px: Double, py: Double, w: Double, top: Double, layer: Int) {
            val cs = doubleArrayOf(-w, -w, w, -w, w, w, -w, w)
            for (f in 0 until 4) {
                val ax = px + cs[2 * f]; val ay = py + cs[2 * f + 1]; val bx = px + cs[(2 * f + 2) % 8]; val by = py + cs[(2 * f + 3) % 8]
                val nxv = (by - ay).let { if (abs(it) < 1e-9) 0.0 else it / abs(it) }; val nyv = (ax - bx).let { if (abs(it) < 1e-9) 0.0 else it / abs(it) }
                val sh = (if (rich) 0.6 + 0.55 * max(0.0, nxv * sunX + nyv * sunY) else 0.9) * 0.9
                var z = 0.0
                while (z < top - 1e-6) {
                    val z1 = min(z + 1.0, top); val v1 = 1.0 - (z1 - z)
                    vert(ax, ay, z, 0.33, 1.0, layer, sh); vert(bx, by, z, 0.67, 1.0, layer, sh); vert(bx, by, z1, 0.67, v1, layer, sh)
                    vert(ax, ay, z, 0.33, 1.0, layer, sh); vert(bx, by, z1, 0.67, v1, layer, sh); vert(ax, ay, z1, 0.33, v1, layer, sh)
                    z = z1
                }
            }
        }
        /** A rounded bush: rings of 9 facets (wide at the foot, belly, shoulder) up to a point, smooth-shaded; each bush takes its own slice of the texture. */
        fun mound(p: MeshPart) {
            val sides = if (detail > 0) 8 else 6; val zs = doubleArrayOf(0.0, 0.5, 0.88, 1.0); val rs = doubleArrayOf(0.92, 1.0, 0.62, 0.0)   // foot, belly, shoulder, a low dome on top
            val u0 = (p.rot / (2 * PI)) * 0.4; val du = 0.6                  // every facet shows a 0.6-wide slice of the texture (its own, shifted: a facet is about as wide as 40 texels), so the florets are not stretched sideways
            fun slope(i: Int): Double { val a = max(0, i - 1); val b = min(3, i + 1); return (rs[b] - rs[a]) * p.r / ((zs[b] - zs[a]) * p.h) }   // dr/dz at ring i
            for (b in 0 until 3) {
                val z0 = p.z + zs[b] * p.h; val z1 = p.z + zs[b + 1] * p.h; val r0 = rs[b] * p.r; val r1 = rs[b + 1] * p.r
                val s0 = slope(b); val s1 = slope(b + 1); val v0 = 0.97 - zs[b] * 0.75; val v1 = 0.97 - zs[b + 1] * 0.75
                for (j in 0 until sides) {
                    val a0 = p.rot + j * 2 * PI / sides; val a1 = a0 + 2 * PI / sides; val c0 = cos(a0); val n0 = sin(a0); val c1 = cos(a1); val n1 = sin(a1)
                    val ua = (u0 + j * 0.37) % 0.4; val ub = ua + du
                    val l00 = lit(c0, n0, -s0, zs[b]); val l01 = lit(c1, n1, -s0, zs[b])
                    if (b == 2) {
                        vert(p.x + r0 * c0, p.y + r0 * n0, z0, ua, v0, p.layer, l00); vert(p.x + r0 * c1, p.y + r0 * n1, z0, ub, v0, p.layer, l01); vert(p.x, p.y, z1, (ua + ub) / 2, v1, p.layer, lit(0.0, 0.0, 1.0, 1.0))
                    } else {
                        val l10 = lit(c0, n0, -s1, zs[b + 1]); val l11 = lit(c1, n1, -s1, zs[b + 1])
                        vert(p.x + r0 * c0, p.y + r0 * n0, z0, ua, v0, p.layer, l00); vert(p.x + r0 * c1, p.y + r0 * n1, z0, ub, v0, p.layer, l01); vert(p.x + r1 * c1, p.y + r1 * n1, z1, ub, v1, p.layer, l11)
                        vert(p.x + r0 * c0, p.y + r0 * n0, z0, ua, v0, p.layer, l00); vert(p.x + r1 * c1, p.y + r1 * n1, z1, ub, v1, p.layer, l11); vert(p.x + r1 * c0, p.y + r1 * n0, z1, ua, v1, p.layer, l10)
                    }
                }
            }
        }
        /** Leaves spread from one point: each a strip of 4 quads that widens and narrows (a leaf's outline) along an arc, its texture running base (v 1) to tip (v 0). */
        fun fan(p: MeshPart) {
            val m = if (detail > 0) 3 else 2
            for (i in 0 until p.n) {
                val a = p.rot + i * 2 * PI / p.n + (hf(i, p.n, 4410) - 0.5) * 0.5; val dx = cos(a); val dy = sin(a)
                val len = p.r * (0.82 + 0.36 * hf(i, (p.x * 7).toInt(), 4411)); val wid = len * p.w
                for (s in 0 until m) {
                    val t0 = s.toDouble() / m; val t1 = (s + 1.0) / m
                    fun cz(t: Double) = p.z + p.h * (2 * t - t * t * (1 + p.droop))
                    fun cw(t: Double) = wid * sin(PI * t.pow(0.8))
                    fun lt(t: Double): Double { val tz = p.h * (2 - 2 * t * (1 + p.droop)); return lit(-dx * tz, -dy * tz, len, t) }   // the leaf's normal: up and away from the arc
                    val d0 = len * t0; val d1 = len * t1; val w0 = cw(t0); val w1 = cw(t1)
                    val lx0 = p.x + dx * d0 - dy * w0; val ly0 = p.y + dy * d0 + dx * w0; val rx0 = p.x + dx * d0 + dy * w0; val ry0 = p.y + dy * d0 - dx * w0
                    val lx1 = p.x + dx * d1 - dy * w1; val ly1 = p.y + dy * d1 + dx * w1; val rx1 = p.x + dx * d1 + dy * w1; val ry1 = p.y + dy * d1 - dx * w1
                    val z0 = cz(t0); val z1 = cz(t1); val s0 = lt(t0); val s1 = lt(t1); val v0 = 1.0 - t0; val v1 = 1.0 - t1
                    vert(lx0, ly0, z0, 0.0, v0, p.layer, s0); vert(rx0, ry0, z0, 1.0, v0, p.layer, s0); vert(rx1, ry1, z1, 1.0, v1, p.layer, s1)
                    vert(lx0, ly0, z0, 0.0, v0, p.layer, s0); vert(rx1, ry1, z1, 1.0, v1, p.layer, s1); vert(lx1, ly1, z1, 0.0, v1, p.layer, s1)
                }
            }
        }
        fun palm(p: MeshPart) {
            trunk(p.x, p.y, 0.15, p.h, p.layer2)
            fan(MeshPart(PART_FAN, p.x, p.y, p.h, p.r * 0.45, p.r, p.layer, p.rot, p.n, 0.17, 1.6, 0))                 // the fronds that arch out and hang
            fan(MeshPart(PART_FAN, p.x, p.y, p.h, p.r * 0.6, p.r * 0.65, p.layer, p.rot + 0.35, 6, 0.17, 0.9, 0))      // a younger ring, held higher
        }
        fun part(p: MeshPart) { when (p.kind) { PART_MOUND -> mound(p); PART_FAN -> fan(p); PART_PALM -> palm(p) } }
        fun tree(ix: Int, iy: Int, t: TreeShape, trunkLayer: Int, crownLayer: Int) {
            val px = ix + t.ox; val py = iy + t.oy
            trunk(px, py, 0.21, t.trunkTop, trunkLayer)
            val sides = if (t.conical) 8 else if (detail > 0) 10 else 8; val hgt = t.crownTop - t.crownBase
            // a tier is rings (height 0..1 of the tier, radius relative) from the bottom up to an apex (radius 0)
            val tiers: Array<DoubleArray> = if (t.conical) arrayOf(          // three stacked cones, each [z0, z1, r] relative to the crown
                doubleArrayOf(0.00, 0.46, 1.00), doubleArrayOf(0.26, 0.76, 0.78), doubleArrayOf(0.54, 1.00, 0.52))
            else arrayOf(doubleArrayOf(0.0, 0.30, 0.55, 0.80, 1.0, 0.50, 0.95, 1.00, 0.78, 0.0))                       // round: z of the rings, then their radii
            val bandsDone = ArrayList<DoubleArray>()
            if (t.conical) for (tier in tiers) bandsDone.add(doubleArrayOf(t.crownBase + tier[0] * hgt, tier[2] * t.crownR, t.crownBase + tier[1] * hgt, 0.0))   // z0, r0, z1, r1 (a cone)
            else { val zs = tiers[0]; for (i in 0 until 4) bandsDone.add(doubleArrayOf(t.crownBase + zs[i] * hgt, zs[5 + i] * t.crownR, t.crownBase + zs[i + 1] * hgt, zs[5 + i + 1] * t.crownR)) }
            // smooth normals: the radial direction and the slope of the profile, averaged over the two bands that meet at a ring
            fun slope(b: DoubleArray) = (b[3] - b[1]) / (b[2] - b[0])             // dr/dz
            for ((bi, b) in bandsDone.withIndex()) {
                val sLow = if (!t.conical && bi > 0) (slope(bandsDone[bi - 1]) + slope(b)) / 2 else slope(b)
                val sHigh = if (!t.conical && bi < bandsDone.size - 1) (slope(b) + slope(bandsDone[bi + 1])) / 2 else slope(b)
                val tLo = (b[0] - t.crownBase) / hgt; val tHi = (b[2] - t.crownBase) / hgt
                val apex = b[3] <= 1e-9
                for (j in 0 until sides) {
                    val a0 = t.rot + j * 2 * PI / sides; val a1 = t.rot + (j + 1) * 2 * PI / sides; val am = (a0 + a1) / 2
                    val c0 = cos(a0); val s0 = sin(a0); val c1 = cos(a1); val s1 = sin(a1)
                    val shLo0 = lit(c0, s0, -sLow, tLo); val shLo1 = lit(c1, s1, -sLow, tLo); val shHi0 = lit(c0, s0, -sHigh, tHi); val shHi1 = lit(c1, s1, -sHigh, tHi)
                    if (apex) { // a cone side: a triangle up to the point (its own normal at the point: along the axis side)
                        vert(px + b[1] * c0, py + b[1] * s0, b[0], 0.0, 1.0, crownLayer, shLo0); vert(px + b[1] * c1, py + b[1] * s1, b[0], 1.0, 1.0, crownLayer, shLo1)
                        vert(px, py, b[2], 0.5, 0.0, crownLayer, lit(cos(am), sin(am), -sHigh, tHi))
                    } else {
                        vert(px + b[1] * c0, py + b[1] * s0, b[0], 0.0, 1.0, crownLayer, shLo0); vert(px + b[1] * c1, py + b[1] * s1, b[0], 1.0, 1.0, crownLayer, shLo1); vert(px + b[3] * c1, py + b[3] * s1, b[2], 1.0, 0.0, crownLayer, shHi1)
                        vert(px + b[1] * c0, py + b[1] * s0, b[0], 0.0, 1.0, crownLayer, shLo0); vert(px + b[3] * c1, py + b[3] * s1, b[2], 1.0, 0.0, crownLayer, shHi1); vert(px + b[3] * c0, py + b[3] * s0, b[2], 0.0, 0.0, crownLayer, shHi0)
                    }
                }
                if (t.conical || bi == 0) { // the underside: a disc, dark (seen from below by whoever walks under the tree)
                    val shd = lit(0.0, 0.0, -1.0, tLo)
                    for (j in 0 until sides) {
                        val a0 = t.rot + j * 2 * PI / sides; val a1 = t.rot + (j + 1) * 2 * PI / sides
                        vert(px, py, b[0], 0.5, 0.5, crownLayer, shd); vert(px + b[1] * cos(a1), py + b[1] * sin(a1), b[0], 1.0, 1.0, crownLayer, shd); vert(px + b[1] * cos(a0), py + b[1] * sin(a0), b[0], 0.0, 1.0, crownLayer, shd)
                    }
                }
            }
        }
        val parts = ArrayList<MeshPart>()
        for (iy in cy * CHUNK until (cy + 1) * CHUNK) for (ix in cx * CHUNK until (cx + 1) * CHUNK) {
            parts.clear(); ow.parts(ix, iy, parts); for (p in parts) part(p)   // plants: in open cells and on the bushes that replace boxes
            if (!isWall(lv, ix, iy)) continue
            val ht = ow.height(ix, iy); if (ht <= 0) continue
            val style = ow.style(ix, iy)
            val tr = ow.tree(ix, iy)
            if (tr != null) { tree(ix, iy, tr, ow.texIndex(style, ht - 1, ht), if (tr.layer >= 0) tr.layer else ow.texIndex(style, 0, ht)); continue }
            if (ow.shaped(ix, iy)) continue
            val cold = if (unstable(lv, ix, iy)) -1.0 else 1.0 // a wall that is not solid (noclip): the shader gives it the cold, wobbling look through a negative shade
            for (side in 0 until 4) { // 0: west (-x)  1: east (+x)  2: south (-y)  3: north (+y)
                val nx = ix + (if (side == 0) -1 else if (side == 1) 1 else 0); val ny = iy + (if (side == 2) -1 else if (side == 3) 1 else 0)
                val nh = if (isWall(lv, nx, ny) && !ow.shaped(nx, ny)) ow.height(nx, ny) else 0 // a tree or a bush is not a box: the wall next to it shows its whole face
                if (ht <= nh) continue
                val nxv = if (side == 0) -1.0 else if (side == 1) 1.0 else 0.0; val nyv = if (side == 2) -1.0 else if (side == 3) 1.0 else 0.0
                val dm = ow.dim(nx, ny) // the cell the face looks onto, as the raycaster takes the cell the ray came from
                val shade = (if (!rich) (if (side >= 2) 0.82 else 1.0) else 0.6 + 0.55 * max(0.0, nxv * sunX + nyv * sunY)) * dm * cold
                for (k in nh until ht) {
                    val layer = ow.texIndex(style, ht - 1 - k, ht)   // unit 0 is the top floor
                    when (side) { // u as the raycaster has it: the texture is never mirrored when seen from outside
                        0 -> quad(ix.toDouble(), iy + 1.0, ix.toDouble(), iy.toDouble(), k.toDouble(), k + 1.0, 0.0, 1.0, layer, shade, ht)
                        1 -> quad(ix + 1.0, iy.toDouble(), ix + 1.0, iy + 1.0, k.toDouble(), k + 1.0, 0.0, 1.0, layer, shade, ht)
                        2 -> quad(ix.toDouble(), iy.toDouble(), ix + 1.0, iy.toDouble(), k.toDouble(), k + 1.0, 0.0, 1.0, layer, shade, ht)
                        else -> quad(ix + 1.0, iy + 1.0, ix.toDouble(), iy + 1.0, k.toDouble(), k + 1.0, 0.0, 1.0, layer, shade, ht)
                    }
                }
            }
        }
        return ChunkMesh(cx, cy, version, out.copyOf(n * STRIDE), n)
    }
}

/** Keeps the meshes of the chunks round the player, building missing ones on worker threads (nearest first) and dropping far ones. */
class ChunkCache(private val ow: OpenWorld, private val lv: Int) {
    private val chunks = ConcurrentHashMap<Long, ChunkMesh>()
    private val queued = ConcurrentHashMap<Long, Boolean>()
    private val queue = LinkedBlockingQueue<Long>()
    @Volatile private var alive = true
    @Volatile var sunX = 0.0; @Volatile var sunY = 0.0; @Volatile var rich = false
    /** Facet detail of the plants (VoxelMesh.build): a cache is built for one value; the renderer starts a new one when the Quality setting asks for another. */
    @Volatile var detail = 1
    private val workers = (1..2).map { n -> Thread({ work() }, "backrooms-chunks-$n").apply { isDaemon = true; start() } }
    private fun key(cx: Int, cy: Int) = (cx.toLong() shl 32) or (cy.toLong() and 0xFFFFFFFFL)

    private fun work() {
        while (alive) {
            val k = try { queue.take() } catch (_: InterruptedException) { return }
            val cx = (k shr 32).toInt(); val cy = k.toInt()
            try { chunks[k] = VoxelMesh.build(ow, lv, cx, cy, 0, sunX, sunY, rich, detail) } catch (_: Throwable) {}
            queued.remove(k)
        }
    }

    /** Builds the 3 x 3 chunks round the player right now (first frame of a level). */
    fun prewarm(px: Double, py: Double) {
        val c0x = floor(px / VoxelMesh.CHUNK).toInt(); val c0y = floor(py / VoxelMesh.CHUNK).toInt()
        for (dy in -1..1) for (dx in -1..1) { val k = key(c0x + dx, c0y + dy); if (!chunks.containsKey(k)) chunks[k] = VoxelMesh.build(ow, lv, c0x + dx, c0y + dy, 0, sunX, sunY, rich, detail) }
    }

    /** The ready chunks within [radius] units of the player (and requests the missing ones). */
    fun visible(px: Double, py: Double, radius: Double): List<ChunkMesh> {
        val r = VoxelMesh.CHUNK.toDouble(); val x0 = floor((px - radius) / r).toInt(); val x1 = floor((px + radius) / r).toInt(); val y0 = floor((py - radius) / r).toInt(); val y1 = floor((py + radius) / r).toInt()
        val out = ArrayList<ChunkMesh>(); val want = ArrayList<Pair<Double, Long>>()
        for (cy in y0..y1) for (cx in x0..x1) {
            val d = hypot((cx + 0.5) * r - px, (cy + 0.5) * r - py); if (d > radius + r) continue
            val k = key(cx, cy); val c = chunks[k]
            if (c != null) out.add(c) else if (queued.putIfAbsent(k, true) == null) want.add(d to k)
        }
        want.sortBy { it.first }; for (w in want) queue.offer(w.second)
        for (k in chunks.keys) { val c = chunks[k] ?: continue; if (hypot((c.cx + 0.5) * r - px, (c.cy + 0.5) * r - py) > radius + 4 * r) chunks.remove(k) }
        return out
    }
    fun close() { alive = false; workers.forEach { it.interrupt() } }
}

/** The camera of the raycaster as a 4x4 matrix (column-major, for OpenGL/Vulkan): the same perspective with its flattened vertical scale `vs` and look up/down shift `hz`. */
object OpenCamera {
    /** Clip space of a world point (px, py, pz up): w = depth along the view direction, x = lateral / pl, y = 2 vs (z - camH) + pitchTerm * depth, z = depth for the depth buffer. */
    fun matrix(x: Double, y: Double, camH: Double, dx: Double, dy: Double, pl: Double, vs: Double, hz: Int, h: Int, near: Double, far: Double): FloatArray {
        val pitch = 1.0 - 2.0 * hz / h
        val a = (far + near) / (far - near); val b = -2.0 * far * near / (far - near)
        val d0 = dx * x + dy * y
        val rows = arrayOf(
            doubleArrayOf(-dy / pl, dx / pl, 0.0, (dy * x - dx * y) / pl),                    // X
            doubleArrayOf(pitch * dx, pitch * dy, 2 * vs, -2 * vs * camH - pitch * d0),        // Y
            doubleArrayOf(a * dx, a * dy, 0.0, b - a * d0),                                    // Z
            doubleArrayOf(dx, dy, 0.0, -d0))                                                   // W
        val m = FloatArray(16)
        for (r in 0 until 4) for (c in 0 until 4) m[c * 4 + r] = rows[r][c].toFloat()
        return m
    }
}
