package com.backrooms.game

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.util.zip.CRC32
import java.util.zip.InflaterInputStream
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Canonical 64x64 RGBA pixels decoded from a supported player-skin PNG. */
class SkinTexture private constructor(val pixels: IntArray, /** 3-pixel-wide arms. */ val slim: Boolean) {
    fun sample(u: Int, v: Int): Int = pixels[v.coerceIn(0, 63) * SIZE + u.coerceIn(0, 63)]

    companion object {
        const val SIZE = 64
        private val signature = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)
        private const val MAX_PNG_BYTES = 8 * 1024 * 1024

        /** Reads a square (32 to 512) or old-format 2:1 (64 to 512 wide), non-interlaced PNG. */
        fun fromPng(bytes: ByteArray): SkinTexture {
            require(bytes.size in 33..MAX_PNG_BYTES) { "PNG size is invalid" }
            require(signature.indices.all { bytes[it] == signature[it] }) { "Skin must be a PNG" }
            val input = DataInputStream(ByteArrayInputStream(bytes, signature.size, bytes.size - signature.size))
            var width = 0; var height = 0; var depth = 0; var colorType = -1; var interlace = -1
            var palette = ByteArray(0); var transparency = ByteArray(0)
            val idat = ByteArrayOutputStream()
            var ended = false
            while (!ended && input.available() >= 12) {
                val length = input.readInt()
                require(length >= 0 && length <= input.available() - 8) { "PNG chunk is truncated" }
                val typeBytes = ByteArray(4); input.readFully(typeBytes)
                val data = ByteArray(length); input.readFully(data)
                val expectedCrc = input.readInt().toLong() and 0xffffffffL
                val crc = CRC32().apply { update(typeBytes); update(data) }.value
                require(expectedCrc == crc) { "PNG checksum mismatch" }
                when (String(typeBytes, Charsets.US_ASCII)) {
                    "IHDR" -> {
                        require(length == 13 && width == 0) { "Invalid PNG header" }
                        DataInputStream(ByteArrayInputStream(data)).use { h ->
                            width = h.readInt(); height = h.readInt(); depth = h.readUnsignedByte()
                            colorType = h.readUnsignedByte(); h.readUnsignedByte(); h.readUnsignedByte(); interlace = h.readUnsignedByte()
                        }
                    }
                    "PLTE" -> palette = data
                    "tRNS" -> transparency = data
                    "IDAT" -> {
                        require(idat.size().toLong() + length <= MAX_PNG_BYTES) { "PNG image data is too large" }
                        idat.write(data)
                    }
                    "IEND" -> ended = true
                }
            }
            require(ended) { "PNG has no end chunk" }
            val legacy = width == height * 2 && width in setOf(64, 128, 256, 512)
            require(legacy || width == height && width in setOf(32, 64, 128, 256, 512)) { "Skin must be square or 2:1, 64 to 512 wide" }
            require(interlace == 0 && (depth == 8 || depth in setOf(1, 2, 4) && (colorType == 0 || colorType == 3))) { "Unsupported PNG pixel format" }
            val channels = when (colorType) { 0, 3 -> 1; 2 -> 3; 4 -> 2; 6 -> 4; else -> error("Unsupported PNG color type") }
            require(colorType != 3 || palette.isNotEmpty() && palette.size % 3 == 0 && palette.size <= 768) { "Invalid PNG palette" }
            val stride = (width * channels * depth + 7) / 8
            val bpp = max(1, channels * depth / 8) // byte distance the PNG filters look back
            val rawSize = Math.multiplyExact(height, Math.addExact(stride, 1))
            val raw = ByteArray(rawSize)
            InflaterInputStream(ByteArrayInputStream(idat.toByteArray())).use { inflater ->
                var offset = 0
                while (offset < raw.size) {
                    val count = inflater.read(raw, offset, raw.size - offset)
                    if (count < 0) break
                    offset += count
                }
                require(offset == raw.size && inflater.read() == -1) { "PNG pixel data length is invalid" }
            }
            val decoded = ByteArray(Math.multiplyExact(height, stride))
            for (row in 0 until height) {
                val src = row * (stride + 1); val dst = row * stride
                val filter = raw[src].toInt() and 255
                require(filter in 0..4) { "Unknown PNG filter" }
                for (column in 0 until stride) {
                    val value = raw[src + 1 + column].toInt() and 255
                    val left = if (column >= bpp) decoded[dst + column - bpp].toInt() and 255 else 0
                    val up = if (row > 0) decoded[dst + column - stride].toInt() and 255 else 0
                    val upperLeft = if (row > 0 && column >= bpp) decoded[dst + column - stride - bpp].toInt() and 255 else 0
                    val predictor = when (filter) {
                        0 -> 0
                        1 -> left
                        2 -> up
                        3 -> (left + up) ushr 1
                        else -> paeth(left, up, upperLeft)
                    }
                    decoded[dst + column] = (value + predictor).toByte()
                }
            }
            val source = IntArray(width * height)
            for (i in source.indices) {
                val offset = i * channels
                // gray value or palette index, for images with fewer than 8 bits per pixel too
                fun packed(): Int {
                    val bit = (i % width) * depth
                    return ((decoded[(i / width) * stride + bit / 8].toInt() and 255) shr (8 - depth - bit % 8)) and ((1 shl depth) - 1)
                }
                val r: Int; val g: Int; val b: Int; val a: Int
                when (colorType) {
                    0 -> { r = packed() * 255 / ((1 shl depth) - 1); g = r; b = r; a = 255 }
                    4 -> { r = decoded[offset].toInt() and 255; g = r; b = r; a = decoded[offset + 1].toInt() and 255 }
                    2 -> { r = decoded[offset].toInt() and 255; g = decoded[offset + 1].toInt() and 255; b = decoded[offset + 2].toInt() and 255; a = 255 }
                    6 -> { r = decoded[offset].toInt() and 255; g = decoded[offset + 1].toInt() and 255; b = decoded[offset + 2].toInt() and 255; a = decoded[offset + 3].toInt() and 255 }
                    else -> {
                        val index = packed()
                        val p = index * 3
                        require(p + 2 < palette.size) { "PNG palette index is out of range" }
                        r = palette[p].toInt() and 255; g = palette[p + 1].toInt() and 255; b = palette[p + 2].toInt() and 255
                        a = transparency.getOrNull(index)?.toInt()?.and(255) ?: 255
                    }
                }
                source[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            // Convert supported resolutions to the same 64-pixel UV space, preserving crisp texels.
            val canonical = IntArray(SIZE * SIZE)
            val rows = if (legacy) SIZE / 2 else SIZE
            for (y in 0 until rows) for (x in 0 until SIZE) {
                canonical[y * SIZE + x] = source[(y * height / rows) * width + (x * width / SIZE)]
            }
            // The next three steps are ported from skinview-utils (MIT), see THIRD_PARTY_LICENSES.md.
            val opaque = (0 until rows * SIZE).all { canonical[it] ushr 24 == 255 }
            if (legacy) mirrorLegacyLimbs(canonical)
            if (opaque) clearOpaqueOverlays(canonical, legacy)
            return SkinTexture(canonical, !legacy && width >= SIZE && isSlim(canonical))
        }

        /** An old 64x32 skin only has the right arm and leg: the left ones are their mirror images. */
        private fun mirrorLegacyLimbs(p: IntArray) {
            fun copy(sx: Int, sy: Int, w: Int, h: Int, dx: Int, dy: Int) {
                for (y in 0 until h) for (x in 0 until w) p[(dy + y) * SIZE + dx + x] = p[(sy + y) * SIZE + sx + w - 1 - x]
            }
            // leg (source x 0.., to 16..) and arm (source x 40.., to 32..): top, bottom, then the four sides with the two flanks swapped
            for ((sx, dx) in listOf(0 to 16, 40 to 32)) {
                copy(sx + 4, 16, 4, 4, dx + 4, 48); copy(sx + 8, 16, 4, 4, dx + 8, 48)
                copy(sx, 20, 4, 12, dx + 8, 52); copy(sx + 4, 20, 4, 12, dx + 4, 52)
                copy(sx + 8, 20, 4, 12, dx, 52); copy(sx + 12, 20, 4, 12, dx + 12, 52)
            }
        }

        /** A skin saved without any transparency would be hidden under its own solid outer layer: clear that layer. */
        private fun clearOpaqueOverlays(p: IntArray, legacy: Boolean) {
            fun clear(c: SkinCuboid) = c.faces.forEach { f ->
                for (y in f.v until f.v + f.height) for (x in f.u until f.u + f.width) p[y * SIZE + x] = 0
            }
            clear(PlayerSkinLayout.headOverlay)
            if (!legacy) with(PlayerSkinLayout) {
                listOf(torsoOverlay, rightArmOverlay, leftArmOverlay, rightLegOverlay, leftLegOverlay).forEach(::clear)
            }
        }

        /** Slim skins leave the 4th arm column unused: transparent, or filled solid black / white. */
        private fun isSlim(p: IntArray): Boolean {
            val unused = intArrayOf(50, 16, 2, 4, 54, 20, 2, 12, 42, 48, 2, 4, 46, 52, 2, 12)
            val colors = ArrayList<Int>()
            for (i in unused.indices step 4)
                for (y in unused[i + 1] until unused[i + 1] + unused[i + 3]) for (x in unused[i] until unused[i] + unused[i + 2]) colors.add(p[y * SIZE + x])
            return colors.any { it ushr 24 != 255 } || colors.all { it == -16777216 } || colors.all { it == -1 }
        }

        private fun paeth(a: Int, b: Int, c: Int): Int {
            val p = a + b - c; val pa = kotlin.math.abs(p - a); val pb = kotlin.math.abs(p - b); val pc = kotlin.math.abs(p - c)
            return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
        }
    }
}

/** UV rectangle for a cuboid face in the canonical 64x64 skin atlas. */
data class SkinFace(val u: Int, val v: Int, val width: Int, val height: Int)

data class SkinCuboid(val faces: List<SkinFace>) { init { require(faces.size == 6) } }

/** Face order: front, right, back, left, top, bottom. */
object PlayerSkinLayout {
    private fun box(x: Int, y: Int, w: Int, h: Int, d: Int) = SkinCuboid(listOf(
        SkinFace(x + d, y + d, w, h), SkinFace(x, y + d, d, h),
        SkinFace(x + d + w + d, y + d, w, h), SkinFace(x + d + w, y + d, d, h),
        SkinFace(x + d, y, w, d), SkinFace(x + d + w, y, w, d)
    ))

    val head = box(0, 0, 8, 8, 8)
    val headOverlay = box(32, 0, 8, 8, 8)
    val torso = box(16, 16, 8, 12, 4)
    val torsoOverlay = box(16, 32, 8, 12, 4)
    val rightArm = box(40, 16, 4, 12, 4)
    val rightArmOverlay = box(40, 32, 4, 12, 4)
    val leftArm = box(32, 48, 4, 12, 4)
    val leftArmOverlay = box(48, 48, 4, 12, 4)
    val rightLeg = box(0, 16, 4, 12, 4)
    val rightLegOverlay = box(0, 32, 4, 12, 4)
    val leftLeg = box(16, 48, 4, 12, 4)
    val leftLegOverlay = box(0, 48, 4, 12, 4)

    val slimRightArm = box(40, 16, 3, 12, 4)
    val slimRightArmOverlay = box(40, 32, 3, 12, 4)
    val slimLeftArm = box(32, 48, 3, 12, 4)
    val slimLeftArmOverlay = box(48, 48, 3, 12, 4)
}

/** Software painter for textured block-figure models, suitable for both Android and desktop renderers. */
object PlayerSkinRenderer {
    private data class Part(val base: SkinCuboid, val overlay: SkinCuboid, val x: Double, val z: Double,
                            val bottom: Double, val width: Double, val depth: Double, val height: Double)
    private data class Vertex(val x: Double, val y: Double, val depth: Double, val u: Double, val v: Double)

    /** Native height of the block figure (top of the head); [draw] scales it to the requested world height. */
    private const val MODEL_HEIGHT = 1.52

    /** One skin pixel in model units: the figure is 32 pixels tall. */
    private const val PX = MODEL_HEIGHT / 32

    // Sizes and positions follow skinview3d's model (MIT). +x is the model's left; positions are in skin pixels.
    private fun part(base: SkinCuboid, overlay: SkinCuboid, x: Int, bottom: Int, w: Int, h: Int, d: Int) =
        Part(base, overlay, x * PX, 0.085 - d * PX / 2, bottom * PX, w * PX, d * PX, h * PX)

    private fun model(slim: Boolean) = with(PlayerSkinLayout) {
        val arm = if (slim) 3 else 4
        listOf(
            part(rightLeg, rightLegOverlay, -4, 0, 4, 12, 4),
            part(leftLeg, leftLegOverlay, 0, 0, 4, 12, 4),
            part(torso, torsoOverlay, -4, 12, 8, 12, 4),
            part(if (slim) slimRightArm else rightArm, if (slim) slimRightArmOverlay else rightArmOverlay, -4 - arm, 12, arm, 12, 4),
            part(if (slim) slimLeftArm else leftArm, if (slim) slimLeftArmOverlay else leftArmOverlay, 4, 12, arm, 12, 4),
            part(head, headOverlay, -4, 24, 8, 8, 8)
        )
    }
    private val classicParts = model(false)
    private val slimParts = model(true)

    /**
     * Draw a player model into an existing raycast frame. [wallDepth] is one distance per screen column
     * (the renderer's wall z-buffer); it prevents the model showing through walls. Coordinates are in
     * world units and the camera uses the game's horizontal yaw/FOV convention.
     */
    fun draw(
        pixels: IntArray, screenWidth: Int, screenHeight: Int, wallDepth: DoubleArray,
        skin: SkinTexture, worldX: Double, worldY: Double, playerYaw: Double,
        cameraX: Double, cameraY: Double, cameraYaw: Double, fovRadians: Double,
        horizon: Int, worldHeight: Double = 1.8, distanceLight: (Double) -> Double = { 1.0 }, verticalScale: Double = 1.0
    ) {
        require(screenWidth > 0 && screenHeight > 0 && pixels.size == screenWidth * screenHeight)
        require(wallDepth.size == screenWidth && fovRadians in 0.0..Math.PI && fovRadians > 0.0 && worldHeight > 0.0)
        val rightX = -kotlin.math.sin(playerYaw); val rightY = kotlin.math.cos(playerYaw)
        val forwardX = kotlin.math.cos(playerYaw); val forwardY = kotlin.math.sin(playerYaw)
        val cosCamera = kotlin.math.cos(cameraYaw); val sinCamera = kotlin.math.sin(cameraYaw)
        val focal = screenWidth / (2.0 * kotlin.math.tan(fovRadians / 2.0))
        val scale = worldHeight / MODEL_HEIGHT
        val order = (if (skin.slim) slimParts else classicParts).sortedByDescending { p -> // painter's algorithm: far parts first, so near arms / legs cover the torso
            val cx = p.x + p.width / 2; val cz = p.z + p.depth / 2
            (worldX + (-rightX * cx + forwardX * cz) * scale - cameraX) * cosCamera + (worldY + (-rightY * cx + forwardY * cz) * scale - cameraY) * sinCamera
        }
        for (part in order) {
            drawBox(pixels, screenWidth, screenHeight, wallDepth, skin, part, true, true, worldX, worldY, rightX, rightY,
                forwardX, forwardY, cameraX, cameraY, cosCamera, sinCamera, focal, horizon, scale, verticalScale, distanceLight)
            drawBox(pixels, screenWidth, screenHeight, wallDepth, skin, part, false, false, worldX, worldY, rightX, rightY,
                forwardX, forwardY, cameraX, cameraY, cosCamera, sinCamera, focal, horizon, scale, verticalScale, distanceLight)
            drawBox(pixels, screenWidth, screenHeight, wallDepth, skin, part, true, false, worldX, worldY, rightX, rightY,
                forwardX, forwardY, cameraX, cameraY, cosCamera, sinCamera, focal, horizon, scale, verticalScale, distanceLight)
        }
    }

    private fun drawBox(pixels: IntArray, sw: Int, sh: Int, wallDepth: DoubleArray, skin: SkinTexture, part: Part,
                       overlay: Boolean, inside: Boolean, worldX: Double, worldY: Double, rightX: Double, rightY: Double,
                       forwardX: Double, forwardY: Double, cameraX: Double, cameraY: Double, cosCamera: Double,
                       sinCamera: Double, focal: Double, horizon: Int, scale: Double, vScale: Double,
                       light: (Double) -> Double) {
        val expand = if (!overlay) 0.0 else if (part.base === PlayerSkinLayout.head) PX / 2 else PX / 4
        val x0 = part.x - expand; val x1 = part.x + part.width + expand
        val z0 = part.z - expand; val z1 = part.z + part.depth + expand
        val y0 = part.bottom - expand; val y1 = part.bottom + part.height + expand
        fun project(px: Double, py: Double, pz: Double): Vertex? {
            val dx = worldX + (-rightX * px + forwardX * pz) * scale - cameraX
            val dy = worldY + (-rightY * px + forwardY * pz) * scale - cameraY
            val depth = dx * cosCamera + dy * sinCamera
            if (depth <= 0.05) return null
            val side = -dx * sinCamera + dy * cosCamera
            return Vertex(sw / 2.0 + side * focal / depth, horizon - py * scale * vScale * focal / depth, depth, 0.0, 0.0)
        }
        // Corners of each face as seen from OUTSIDE: top-left, top-right, bottom-right, bottom-left. +x is the model's left, +z its front.
        val faces = arrayOf(
            arrayOf(project(x0, y1, z1), project(x1, y1, z1), project(x1, y0, z1), project(x0, y0, z1)), // front
            arrayOf(project(x0, y1, z0), project(x0, y1, z1), project(x0, y0, z1), project(x0, y0, z0)), // the model's right side
            arrayOf(project(x1, y1, z0), project(x0, y1, z0), project(x0, y0, z0), project(x1, y0, z0)), // back
            arrayOf(project(x1, y1, z1), project(x1, y1, z0), project(x1, y0, z0), project(x1, y0, z1)), // the model's left side
            arrayOf(project(x0, y1, z0), project(x1, y1, z0), project(x1, y1, z1), project(x0, y1, z1)), // top
            arrayOf(project(x0, y0, z1), project(x1, y0, z1), project(x1, y0, z0), project(x0, y0, z0))  // bottom
        )
        val uvFaces = (if (overlay) part.overlay else part.base).faces
        for (fi in faces.indices) {
            val q = faces[fi]
            val tl = q[0] ?: continue; val tr = q[1] ?: continue; val br = q[2] ?: continue; val bl = q[3] ?: continue
            if (((tr.x - tl.x) * (br.y - tr.y) - (tr.y - tl.y) * (br.x - tr.x) <= 0.0) != inside) continue // front faces, or with [inside] the far ones
            val f = uvFaces[fi]; val u0 = f.u.toDouble(); val u1 = u0 + f.width - 0.001
            var v0 = f.v.toDouble(); var v1 = v0 + f.height - 0.001
            if (fi == 5) v0 = v1.also { v1 = v0 } // the underside is stored upside down
            val a = tl.copy(u = u0, v = v0); val b = tr.copy(u = u1, v = v0); val c = br.copy(u = u1, v = v1); val d = bl.copy(u = u0, v = v1)
            triangle(pixels, sw, sh, wallDepth, skin, a, b, c, overlay, light)
            triangle(pixels, sw, sh, wallDepth, skin, a, c, d, overlay, light)
        }
    }

    private fun triangle(pixels: IntArray, sw: Int, sh: Int, wallDepth: DoubleArray, skin: SkinTexture,
                         a: Vertex, b: Vertex, c: Vertex, overlay: Boolean, light: (Double) -> Double) {
        val minX = max(0, floor(min(a.x, min(b.x, c.x))).toInt())
        val maxX = min(sw - 1, ceil(max(a.x, max(b.x, c.x))).toInt())
        val minY = max(0, floor(min(a.y, min(b.y, c.y))).toInt())
        val maxY = min(sh - 1, ceil(max(a.y, max(b.y, c.y))).toInt())
        if (minX > maxX || minY > maxY) return
        val area = edge(a.x, a.y, b.x, b.y, c.x, c.y)
        if (kotlin.math.abs(area) < 1e-9) return
        val ia = 1.0 / a.depth; val ib = 1.0 / b.depth; val ic = 1.0 / c.depth
        for (py in minY..maxY) for (px in minX..maxX) {
            val w0 = edge(b.x, b.y, c.x, c.y, px + 0.5, py + 0.5) / area
            val w1 = edge(c.x, c.y, a.x, a.y, px + 0.5, py + 0.5) / area
            val w2 = 1.0 - w0 - w1
            if (w0 < -1e-8 || w1 < -1e-8 || w2 < -1e-8) continue
            val invDepth = w0 * ia + w1 * ib + w2 * ic
            if (invDepth <= 0.0) continue
            val depth = 1.0 / invDepth
            if (depth >= wallDepth[px]) continue
            val u = ((w0 * a.u * ia + w1 * b.u * ib + w2 * c.u * ic) / invDepth).toInt().coerceIn(0, 63)
            val v = ((w0 * a.v * ia + w1 * b.v * ib + w2 * c.v * ic) / invDepth).toInt().coerceIn(0, 63)
            val color = if (overlay) skin.sample(u, v) else skin.sample(u, v) or -16777216 // the body itself is never see-through
            val alpha = color ushr 24
            if (alpha == 0) continue
            val factor = light(depth).coerceIn(0.0, 1.5)
            val shaded = (alpha shl 24) or
                (((color shr 16 and 255) * factor).toInt().coerceIn(0, 255) shl 16) or
                (((color shr 8 and 255) * factor).toInt().coerceIn(0, 255) shl 8) or
                ((color and 255) * factor).toInt().coerceIn(0, 255)
            val index = py * sw + px
            if (alpha == 255) pixels[index] = shaded else pixels[index] = blend(pixels[index], shaded, alpha)
        }
    }

    private fun edge(ax: Double, ay: Double, bx: Double, by: Double, x: Double, y: Double) =
        (x - ax) * (by - ay) - (y - ay) * (bx - ax)

    private fun blend(dst: Int, src: Int, alpha: Int): Int {
        val inverse = 255 - alpha
        val r = (((dst shr 16 and 255) * inverse) + ((src shr 16 and 255) * alpha)) / 255
        val g = (((dst shr 8 and 255) * inverse) + ((src shr 8 and 255) * alpha)) / 255
        val b = (((dst and 255) * inverse) + ((src and 255) * alpha)) / 255
        return (255 shl 24) or (r shl 16) or (g shl 8) or b
    }
}
