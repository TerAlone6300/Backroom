package com.backrooms.game
// BbModel.kt - minimal Blockbench free-mesh (.bbmodel) loader + software rasterizer.
// Used to draw the Almond Water bottle as a real 3D mesh on the Canvas (software) path.
// GPU paths keep the improved 2D sprite for performance.

import java.io.InputStream
import java.util.Base64
import kotlin.math.*

/** One textured triangle in model space. */
class BbTri(
    val ax: Float, val ay: Float, val az: Float,
    val bx: Float, val by: Float, val bz: Float,
    val cx: Float, val cy: Float, val cz: Float,
    val au: Float, val av: Float,
    val bu: Float, val bv: Float,
    val cu: Float, val cv: Float,
    val tex: Int
)

/** A loaded Blockbench free model. */
class BbModel(
    val tris: Array<BbTri>,
    val textures: Array<IntArray>,   // ARGB, row-major
    val texW: IntArray,
    val texH: IntArray,
    val minY: Float,
    val maxY: Float
) {
    val height get() = maxY - minY

    companion object {
        /** Parse a .bbmodel from an input stream. Returns null on any error. */
        @Suppress("UNCHECKED_CAST")
        fun load(stream: InputStream): BbModel? = runCatching {
            val text = stream.bufferedReader().use { it.readText() }
            val root = MiniJson.parse(text) as? Map<*, *> ?: return null
            val elements = root["elements"] as? List<*> ?: return null
            val texArr = root["textures"] as? List<*> ?: emptyList<Any>()

            // Decode textures (embedded base64 PNGs)
            val textures = ArrayList<IntArray>()
            val texW = ArrayList<Int>()
            val texH = ArrayList<Int>()
            val uvW = ArrayList<Float>(); val uvH = ArrayList<Float>() // Blockbench UV space size (can differ from the pixel size)
            for (tAny in texArr) {
                val t = tAny as? Map<*, *> ?: continue
                uvW.add((t["uv_width"] as? Number)?.toFloat() ?: 0f); uvH.add((t["uv_height"] as? Number)?.toFloat() ?: 0f)
                val src = t["source"] as? String ?: ""
                if (!src.startsWith("data:image")) {
                    textures.add(IntArray(4) { 0xFF1685E8.toInt() })
                    texW.add(2); texH.add(2)
                    continue
                }
                val b64 = src.substringAfter(",")
                val bytes = Base64.getDecoder().decode(b64)
                val decoded = decodePngRgba(bytes)
                if (decoded != null) {
                    textures.add(decoded.third)
                    texW.add(decoded.first)
                    texH.add(decoded.second)
                } else {
                    textures.add(IntArray(4) { 0xFF1685E8.toInt() })
                    texW.add(2); texH.add(2)
                }
            }
            if (textures.isEmpty()) {
                textures.add(IntArray(4) { 0xFF1685E8.toInt() })
                texW.add(2); texH.add(2); uvW.add(0f); uvH.add(0f)
            }

            val tris = ArrayList<BbTri>()
            var minY = Float.POSITIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY

            for (elAny in elements) {
                val el = elAny as? Map<*, *> ?: continue
                if ((el["type"] as? String) != "mesh") continue
                val origin = el["origin"] as? List<*>
                val ox = (origin?.getOrNull(0) as? Number)?.toFloat() ?: 0f
                val oy = (origin?.getOrNull(1) as? Number)?.toFloat() ?: 0f
                val oz = (origin?.getOrNull(2) as? Number)?.toFloat() ?: 0f
                val rot = el["rotation"] as? List<*>
                val rx = Math.toRadians(((rot?.getOrNull(0) as? Number)?.toDouble() ?: 0.0)).toFloat()
                val ry = Math.toRadians(((rot?.getOrNull(1) as? Number)?.toDouble() ?: 0.0)).toFloat()
                val rz = Math.toRadians(((rot?.getOrNull(2) as? Number)?.toDouble() ?: 0.0)).toFloat()

                val vertsObj = el["vertices"] as? Map<*, *> ?: continue
                val faces = el["faces"] as? Map<*, *> ?: continue

                for ((_, faceAny) in faces) {
                    val face = faceAny as? Map<*, *> ?: continue
                    val vnames = face["vertices"] as? List<*> ?: continue
                    val uvObj = face["uv"] as? Map<*, *> ?: continue
                    val texIdx = ((face["texture"] as? Number)?.toInt() ?: 0).coerceIn(0, textures.size - 1)
                    val n = vnames.size
                    if (n < 3) continue

                    fun vert(i: Int): FloatArray {
                        val name = vnames[i] as String
                        val p = vertsObj[name] as List<*>
                        var x = (p[0] as Number).toFloat(); var y = (p[1] as Number).toFloat(); var z = (p[2] as Number).toFloat()
                        // element rotation around its origin (Blockbench order: X first, then Y, then Z)
                        if (rx != 0f) { val c = cos(rx); val sn = sin(rx); val ny = y * c - z * sn; z = y * sn + z * c; y = ny }
                        if (ry != 0f) { val c = cos(ry); val sn = sin(ry); val nx = x * c + z * sn; z = -x * sn + z * c; x = nx }
                        if (rz != 0f) { val c = cos(rz); val sn = sin(rz); val nx = x * c - y * sn; y = x * sn + y * c; x = nx }
                        x += ox; y += oy; z += oz
                        minY = min(minY, y); maxY = max(maxY, y)
                        val uv = uvObj[name] as List<*>
                        val tw = (uvW[texIdx].takeIf { it > 0f } ?: texW[texIdx].toFloat()).coerceAtLeast(1f)
                        val th = (uvH[texIdx].takeIf { it > 0f } ?: texH[texIdx].toFloat()).coerceAtLeast(1f)
                        val u = (uv[0] as Number).toFloat() / tw
                        val v = (uv[1] as Number).toFloat() / th
                        return floatArrayOf(x, y, z, u, v)
                    }

                    val v0 = vert(0)
                    for (i in 1 until n - 1) {
                        val v1 = vert(i)
                        val v2 = vert(i + 1)
                        tris.add(BbTri(
                            v0[0], v0[1], v0[2], v1[0], v1[1], v1[2], v2[0], v2[1], v2[2],
                            v0[3], v0[4], v1[3], v1[4], v2[3], v2[4], texIdx
                        ))
                    }
                }
            }

            if (tris.isEmpty()) return null
            BbModel(tris.toTypedArray(), textures.toTypedArray(), texW.toIntArray(), texH.toIntArray(), minY, maxY)
        }.getOrNull()

        /**
         * Minimal PNG RGBA decoder with basic filter support (None / Sub / Up / Average / Paeth).
         * Good enough for the solid-ish textures in the almond water model.
         */
        private fun decodePngRgba(bytes: ByteArray): Triple<Int, Int, IntArray>? = runCatching {
            require(bytes.size > 24 && bytes[0] == 0x89.toByte())
            var pos = 8
            var width = 0; var height = 0; var colorType = 0
            val idat = java.io.ByteArrayOutputStream()
            while (pos + 8 <= bytes.size) {
                val len = ((bytes[pos].toInt() and 0xFF) shl 24) or ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
                        ((bytes[pos + 2].toInt() and 0xFF) shl 8) or (bytes[pos + 3].toInt() and 0xFF)
                val type = String(bytes, pos + 4, 4, Charsets.US_ASCII)
                pos += 8
                when (type) {
                    "IHDR" -> {
                        width = ((bytes[pos].toInt() and 0xFF) shl 24) or ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
                                ((bytes[pos + 2].toInt() and 0xFF) shl 8) or (bytes[pos + 3].toInt() and 0xFF)
                        height = ((bytes[pos + 4].toInt() and 0xFF) shl 24) or ((bytes[pos + 5].toInt() and 0xFF) shl 16) or
                                ((bytes[pos + 6].toInt() and 0xFF) shl 8) or (bytes[pos + 7].toInt() and 0xFF)
                        colorType = bytes[pos + 9].toInt() and 0xFF
                    }
                    "IDAT" -> idat.write(bytes, pos, len)
                    "IEND" -> { pos = bytes.size }
                }
                pos += len + 4
            }
            require(width > 0 && height > 0)
            val channels = when (colorType) { 2 -> 3; 6 -> 4; 0 -> 1; else -> error("ct") }
            val inflater = java.util.zip.Inflater()
            inflater.setInput(idat.toByteArray())
            val raw = ByteArray((width * channels + 1) * height)
            val n = inflater.inflate(raw)
            inflater.end()
            require(n > 0)

            val px = IntArray(width * height)
            val stride = width * channels
            var src = 0
            val prev = ByteArray(stride)
            val cur = ByteArray(stride)
            for (y in 0 until height) {
                val filter = raw[src++].toInt() and 0xFF
                System.arraycopy(raw, src, cur, 0, stride)
                src += stride
                for (i in 0 until stride) {
                    val left = if (i >= channels) cur[i - channels].toInt() and 0xFF else 0
                    val up = prev[i].toInt() and 0xFF
                    val upLeft = if (i >= channels) prev[i - channels].toInt() and 0xFF else 0
                    val val_ = cur[i].toInt() and 0xFF
                    cur[i] = when (filter) {
                        0 -> val_.toByte()
                        1 -> ((val_ + left) and 0xFF).toByte()
                        2 -> ((val_ + up) and 0xFF).toByte()
                        3 -> ((val_ + (left + up) / 2) and 0xFF).toByte()
                        4 -> ((val_ + paeth(left, up, upLeft)) and 0xFF).toByte()
                        else -> val_.toByte()
                    }
                }
                for (x in 0 until width) {
                    val i = x * channels
                    val r: Int; val g: Int; val b: Int; val a: Int
                    when (channels) {
                        1 -> { r = cur[i].toInt() and 0xFF; g = r; b = r; a = 255 }
                        3 -> { r = cur[i].toInt() and 0xFF; g = cur[i + 1].toInt() and 0xFF; b = cur[i + 2].toInt() and 0xFF; a = 255 }
                        else -> { r = cur[i].toInt() and 0xFF; g = cur[i + 1].toInt() and 0xFF; b = cur[i + 2].toInt() and 0xFF; a = cur[i + 3].toInt() and 0xFF }
                    }
                    px[y * width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
                System.arraycopy(cur, 0, prev, 0, stride)
            }
            Triple(width, height, px)
        }.getOrNull()

        private fun paeth(a: Int, b: Int, c: Int): Int {
            val p = a + b - c
            val pa = abs(p - a); val pb = abs(p - b); val pc = abs(p - c)
            return when {
                pa <= pb && pa <= pc -> a
                pb <= pc -> b
                else -> c
            }
        }
    }
}

/** Software drawer for a BbModel. Perspective-correct, depth-tested against the wall buffer. */
object BbModelRenderer {
    private data class V(val x: Double, val y: Double, val depth: Double, val u: Double, val v: Double, val tex: Int)
    /** The bottle always faces the camera; turning it a little shows the carry loop on the cap at an angle (face-on it is a thin edge). */
    private val VIEW_YAW = Math.toRadians(35.0)

    /**
     * Draw [model] at world position (worldX, worldY), scaled so its height becomes [worldHeight].
     * The bottle faces the camera. Writes into [pixels] with the same conventions as PlayerSkinRenderer.
     * The vertical projection is the raycaster's own, so the model stands on the floor at every distance: a point [height] above the floor lands on row
     * [horizon] + ([eye] - height) * [verticalFocal] / depth, where [horizon] is Renderer.horizon (it moves with pitch and bob), [eye] the camera height (Game.camH) and
     * [verticalFocal] = H * vs. The defaults (middle of the screen, eye 0.5, H) are the old, wrong guess that only fits one distance.
     */
    fun draw(
        pixels: IntArray, sw: Int, sh: Int, wallDepth: DoubleArray,
        model: BbModel,
        worldX: Double, worldY: Double,
        camX: Double, camY: Double, camDir: Double,
        planeX: Double, planeY: Double,
        worldHeight: Double = 0.32,
        light: (Double) -> Double = { d -> (1.0 / (1.0 + d * 0.12)).coerceIn(0.25, 1.2) },
        horizon: Double = sh / 2.0, eye: Double = 0.5, verticalFocal: Double = sh.toDouble()
    ) {
        if (model.tris.isEmpty()) return
        val dirX = cos(camDir); val dirY = sin(camDir)
        val scale = (worldHeight / model.height.coerceAtLeast(0.001f)).toFloat()
        val dx = worldX - camX
        val dy = worldY - camY
        val invDet = 1.0 / (planeX * dirY - dirX * planeY)
        val yc = cos(VIEW_YAW); val ys = sin(VIEW_YAW)

        for (tri in model.tris) {
            val a = project(tri.ax, tri.ay, tri.az, scale, dx, dy, dirX, dirY, planeX, planeY, invDet, sw, camDir, tri.au, tri.av, tri.tex, yc, ys, model.minY, horizon, eye, verticalFocal) ?: continue
            val b = project(tri.bx, tri.by, tri.bz, scale, dx, dy, dirX, dirY, planeX, planeY, invDet, sw, camDir, tri.bu, tri.bv, tri.tex, yc, ys, model.minY, horizon, eye, verticalFocal) ?: continue
            val c = project(tri.cx, tri.cy, tri.cz, scale, dx, dy, dirX, dirY, planeX, planeY, invDet, sw, camDir, tri.cu, tri.cv, tri.tex, yc, ys, model.minY, horizon, eye, verticalFocal) ?: continue
            raster(pixels, sw, sh, wallDepth, model, a, b, c, light)
        }
    }

    private fun project(
        mx: Float, my: Float, mz: Float,
        scale: Float,
        dx: Double, dy: Double,
        dirX: Double, dirY: Double, planeX: Double, planeY: Double, invDet: Double,
        sw: Int, camDir: Double,
        u: Float, v: Float, tex: Int, yc: Double, ys: Double,
        minY: Float, horizon: Double, eye: Double, verticalFocal: Double
    ): V? {
        // Model: Y up. Game: X/Y floor plane, height is vertical.
        val side = (mx * yc + mz * ys) * scale
        val forward = (-mx * ys + mz * yc) * scale
        val height = (my - minY) * scale   // above the floor: the model's lowest point stands on it, whatever its own origin

        val wx = dx + side * cos(camDir + PI / 2) + forward * cos(camDir)
        val wy = dy + side * sin(camDir + PI / 2) + forward * sin(camDir)

        val transformX = invDet * (dirY * wx - dirX * wy)
        val transformY = invDet * (-planeY * wx + planeX * wy)
        if (transformY <= 0.05) return null
        val depth = transformY
        val screenX = (sw / 2.0) * (1.0 + transformX / transformY)
        val screenY = horizon + (eye - height) * verticalFocal / transformY
        return V(screenX, screenY, depth, u.toDouble(), v.toDouble(), tex)
    }

    private fun raster(
        pixels: IntArray, sw: Int, sh: Int, wallDepth: DoubleArray,
        model: BbModel, a: V, b: V, c: V, light: (Double) -> Double
    ) {
        val minX = max(0, floor(min(a.x, min(b.x, c.x))).toInt())
        val maxX = min(sw - 1, ceil(max(a.x, max(b.x, c.x))).toInt())
        val minY = max(0, floor(min(a.y, min(b.y, c.y))).toInt())
        val maxY = min(sh - 1, ceil(max(a.y, max(b.y, c.y))).toInt())
        if (minX > maxX || minY > maxY) return
        val area = edge(a.x, a.y, b.x, b.y, c.x, c.y)
        if (abs(area) < 1e-9) return
        val ia = 1.0 / a.depth; val ib = 1.0 / b.depth; val ic = 1.0 / c.depth
        val ti = a.tex.coerceIn(0, model.textures.size - 1)
        val tex = model.textures[ti]
        val tw = model.texW[ti]
        val th = model.texH[ti]
        for (py in minY..maxY) for (px in minX..maxX) {
            val w0 = edge(b.x, b.y, c.x, c.y, px + 0.5, py + 0.5) / area
            val w1 = edge(c.x, c.y, a.x, a.y, px + 0.5, py + 0.5) / area
            val w2 = 1.0 - w0 - w1
            if (w0 < -1e-8 || w1 < -1e-8 || w2 < -1e-8) continue
            val invDepth = w0 * ia + w1 * ib + w2 * ic
            if (invDepth <= 0.0) continue
            val depth = 1.0 / invDepth
            if (depth >= wallDepth[px]) continue
            val uu = (w0 * a.u * ia + w1 * b.u * ib + w2 * c.u * ic) / invDepth
            val vv = (w0 * a.v * ia + w1 * b.v * ib + w2 * c.v * ic) / invDepth
            val tx = (uu * tw).toInt().coerceIn(0, tw - 1)
            val ty = (vv * th).toInt().coerceIn(0, th - 1)
            val color = tex[ty * tw + tx]
            val alpha = color ushr 24
            if (alpha == 0) continue
            val factor = light(depth).coerceIn(0.0, 1.5)
            val shaded = (alpha shl 24) or
                (((color shr 16 and 255) * factor).toInt().coerceIn(0, 255) shl 16) or
                (((color shr 8 and 255) * factor).toInt().coerceIn(0, 255) shl 8) or
                ((color and 255) * factor).toInt().coerceIn(0, 255)
            val index = py * sw + px
            if (alpha == 255) pixels[index] = shaded
            else pixels[index] = blend(pixels[index], shaded, alpha)
        }
    }

    private fun edge(ax: Double, ay: Double, bx: Double, by: Double, x: Double, y: Double) =
        (x - ax) * (by - ay) - (y - ay) * (bx - ax)

    private fun blend(dst: Int, src: Int, alpha: Int): Int {
        val inv = 255 - alpha
        val r = (((dst shr 16 and 255) * inv) + ((src shr 16 and 255) * alpha)) / 255
        val g = (((dst shr 8 and 255) * inv) + ((src shr 8 and 255) * alpha)) / 255
        val b = (((dst and 255) * inv) + ((src and 255) * alpha)) / 255
        return (255 shl 24) or (r shl 16) or (g shl 8) or b
    }
}

/** Global holder for the almond-water model (loaded once). */
object AlmondWaterModel {
    @Volatile private var model: BbModel? = null
    @Volatile private var tried = false

    fun get(assetReader: (String) -> InputStream?): BbModel? {
        if (tried) return model
        synchronized(this) {
            if (tried) return model
            tried = true
            model = assetReader("models/Almond_Water_Bottle.bbmodel")?.use { BbModel.load(it) }
            // Fallbacks for desktop / local testing
            if (model == null) {
                val candidates = listOf(
                    "assets/models/Almond_Water_Bottle.bbmodel",
                    "app/src/main/assets/models/Almond_Water_Bottle.bbmodel",
                    "BackroomRepo/app/src/main/assets/models/Almond_Water_Bottle.bbmodel"
                )
                for (c in candidates) {
                    val f = java.io.File(c)
                    if (f.isFile) {
                        model = f.inputStream().use { BbModel.load(it) }
                        if (model != null) break
                    }
                }
            }
            return model
        }
    }
}
