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
    fun build(ow: OpenWorld, lv: Int, cx: Int, cy: Int, version: Int, sunX: Double, sunY: Double, rich: Boolean): ChunkMesh {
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
        fun tree(ix: Int, iy: Int, t: TreeShape, trunkLayer: Int, crownLayer: Int) {
            val px = ix + t.ox; val py = iy + t.oy
            // trunk: 4 faces, one quad per floor, up into the crown
            val w = 0.21; val cs = doubleArrayOf(-w, -w, w, -w, w, w, -w, w)
            for (f in 0 until 4) {
                val ax = px + cs[2 * f]; val ay = py + cs[2 * f + 1]; val bx = px + cs[(2 * f + 2) % 8]; val by = py + cs[(2 * f + 3) % 8]
                val nxv = (by - ay).let { if (abs(it) < 1e-9) 0.0 else it / abs(it) }; val nyv = (ax - bx).let { if (abs(it) < 1e-9) 0.0 else it / abs(it) }
                val sh = (if (rich) 0.6 + 0.55 * max(0.0, nxv * sunX + nyv * sunY) else 0.9) * 0.9
                var z = 0.0
                while (z < t.trunkTop - 1e-6) {
                    val z1 = min(z + 1.0, t.trunkTop); val v1 = 1.0 - (z1 - z)
                    vert(ax, ay, z, 0.33, 1.0, trunkLayer, sh); vert(bx, by, z, 0.67, 1.0, trunkLayer, sh); vert(bx, by, z1, 0.67, v1, trunkLayer, sh)
                    vert(ax, ay, z, 0.33, 1.0, trunkLayer, sh); vert(bx, by, z1, 0.67, v1, trunkLayer, sh); vert(ax, ay, z1, 0.33, v1, trunkLayer, sh)
                    z = z1
                }
            }
            val sides = if (t.conical) 8 else 12; val hgt = t.crownTop - t.crownBase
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
        for (iy in cy * CHUNK until (cy + 1) * CHUNK) for (ix in cx * CHUNK until (cx + 1) * CHUNK) {
            if (!isWall(lv, ix, iy)) continue
            val ht = ow.height(ix, iy); if (ht <= 0) continue
            val style = ow.style(ix, iy)
            val tr = ow.tree(ix, iy)
            if (tr != null) { tree(ix, iy, tr, ow.texIndex(style, ht - 1, ht), ow.texIndex(style, 0, ht)); continue }
            val cold = if (unstable(lv, ix, iy)) -1.0 else 1.0 // a wall that is not solid (noclip): the shader gives it the cold, wobbling look through a negative shade
            for (side in 0 until 4) { // 0: west (-x)  1: east (+x)  2: south (-y)  3: north (+y)
                val nx = ix + (if (side == 0) -1 else if (side == 1) 1 else 0); val ny = iy + (if (side == 2) -1 else if (side == 3) 1 else 0)
                val nh = if (isWall(lv, nx, ny) && ow.tree(nx, ny) == null) ow.height(nx, ny) else 0 // a tree is thin: the wall next to it shows its whole face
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
    private val workers = (1..2).map { n -> Thread({ work() }, "backrooms-chunks-$n").apply { isDaemon = true; start() } }
    private fun key(cx: Int, cy: Int) = (cx.toLong() shl 32) or (cy.toLong() and 0xFFFFFFFFL)

    private fun work() {
        while (alive) {
            val k = try { queue.take() } catch (_: InterruptedException) { return }
            val cx = (k shr 32).toInt(); val cy = k.toInt()
            try { chunks[k] = VoxelMesh.build(ow, lv, cx, cy, 0, sunX, sunY, rich) } catch (_: Throwable) {}
            queued.remove(k)
        }
    }

    /** Builds the 3 x 3 chunks round the player right now (first frame of a level). */
    fun prewarm(px: Double, py: Double) {
        val c0x = floor(px / VoxelMesh.CHUNK).toInt(); val c0y = floor(py / VoxelMesh.CHUNK).toInt()
        for (dy in -1..1) for (dx in -1..1) { val k = key(c0x + dx, c0y + dy); if (!chunks.containsKey(k)) chunks[k] = VoxelMesh.build(ow, lv, c0x + dx, c0y + dy, 0, sunX, sunY, rich) }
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
