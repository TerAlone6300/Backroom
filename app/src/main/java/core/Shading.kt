package com.backrooms.game
// Shading.kt - texture filtering, ambient occlusion and lamp glow of the indoor renderer. assets/shaders/scene.glsl repeats
// every formula here: change both (tools/scene-test compares the two pictures).
import kotlin.math.*

object Shading {
    /** 0xRRGGBB blend, f of 256 towards b (two channels at a time). */
    fun mix(a: Int, b: Int, f: Int): Int {
        val g = 256 - f
        return ((((a and 0xFF00FF) * g + (b and 0xFF00FF) * f) ushr 8) and 0xFF00FF) or
            ((((a and 0x00FF00) * g + (b and 0x00FF00) * f) ushr 8) and 0x00FF00)
    }

    /** Colour of [t] at (u, v) in 0..1 (u wraps). [smooth] = bilinear; [clampV] keeps a wall's top and skirting from bleeding into each other. */
    fun sample(t: MipTex, u: Double, v: Double, level: Int, smooth: Boolean, clampV: Boolean): Int {
        val bits = 9 - level; val size = 1 shl bits; val mask = size - 1
        val p = t.mip[level]
        if (!smooth) return p[(((v * size).toInt() and mask) shl bits) or ((u * size).toInt() and mask)]
        val uf = (u * size * 256).toInt() - 128
        var vf = (v * size * 256).toInt() - 128
        if (clampV) vf = vf.coerceIn(0, mask * 256)
        val x0 = (uf shr 8) and mask; val x1 = (x0 + 1) and mask
        val y0 = ((vf shr 8) and mask) shl bits; val y1 = (((vf shr 8) + 1) and mask) shl bits
        val fx = uf and 255
        return mix(mix(p[y0 or x0], p[y0 or x1], fx), mix(p[y1 or x0], p[y1 or x1], fx), vf and 255)
    }

    /** Mip level in 16ths. t2 = (texels of the largest mip under one pixel across) x (the same, down). Biased a little towards sharp. */
    fun lod16(t2: Double): Int = ((0.5 * log2(t2) - 0.3).coerceIn(0.0, 8.9375) * 16).toInt()

    private val BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)
    /** The mip for one pixel: dithered between the two nearest, so no bands show where the level changes. */
    fun level(l16: Int, x: Int, y: Int, dither: Boolean) = (l16 + if (dither) BAYER[(y and 3) * 4 + (x and 3)] else 8) shr 4

    private fun dip(d: Double, reach: Double): Double { val t = 1 - d / reach; return if (t > 0) t * t else 0.0 }
    /** dip(d, 0.45) without the division: this one runs for every floor pixel beside a wall. */
    private fun near(d: Double): Double { val t = 1 - d * (1 / 0.45); return if (t > 0) t * t else 0.0 }

    /**
     * Light left on a floor or ceiling point at (fx, fy) inside its cell, next to walls. [near] has a bit per wall
     * neighbour: 1 west, 2 east, 4 north, 8 south, 16 NW, 32 NE, 64 SW, 128 SE; 256 = the cell itself is a wall (the point
     * is behind a wall face: only seen where a wall's edge pixel is blended).
     */
    fun corner(near: Int, fx: Double, fy: Double, strength: Double): Double {
        if (near == 0) return 1.0
        if (near and 256 != 0) return 1 - strength
        val w = near(fx); val e = near(1 - fx); val n = near(fy); val s = near(1 - fy)
        var ex = 0.0; var ey = 0.0
        if (near and 1 != 0) ex = w
        if (near and 2 != 0 && e > ex) ex = e
        if (near and 4 != 0) ey = n
        if (near and 8 != 0 && s > ey) ey = s
        var k = (1 - strength * ex) * (1 - strength * ey)
        // walls that only touch this cell at a corner
        if (near and (1 or 4 or 16) == 16) k *= 1 - strength * w * n
        if (near and (2 or 4 or 32) == 32) k *= 1 - strength * e * n
        if (near and (1 or 8 or 64) == 64) k *= 1 - strength * w * s
        if (near and (2 or 8 or 128) == 128) k *= 1 - strength * e * s
        return k
    }

    /** Walls, v = 0 at the ceiling and 1 at the floor: darker in both joints, brighter towards the lamps above. */
    fun wallShade(v: Double) = (1.08 - 0.16 * v) * (1 - 0.28 * dip(v, 0.18)) * (1 - 0.42 * dip(1 - v, 0.24))

    /** Inner corner of a wall face, `along` it from 0 to 1; low / high: a wall stands in front of that end. */
    fun innerCorner(along: Double, low: Boolean, high: Boolean) =
        (1 - (if (low) 0.4 * dip(along, 0.35) else 0.0)) * (1 - (if (high) 0.4 * dip(1 - along, 0.35) else 0.0))

    /** Light spilling over the ceiling round a lamp panel; (dx, dy) from the middle of the nearest panel cell. */
    fun glow(dx: Double, dy: Double): Double {
        val ex = abs(dx) - 0.5; val ey = abs(dy) - 0.5
        var d2 = 0.0 // squared distance from the panel's edge
        if (ex > 0) d2 = ex * ex
        if (ey > 0) d2 += ey * ey
        if (d2 >= 0.5) return 0.0 // most of the ceiling
        val t = 1 - 2 * d2
        return 0.3 * t * t
    }
}
