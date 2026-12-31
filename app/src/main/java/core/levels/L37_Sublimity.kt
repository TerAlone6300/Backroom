package com.backrooms.game
// L37_Sublimity.kt - Level 37: Sublimity. Shared by desktop and Android (pure Kotlin/JVM, no AWT/Android imports).
import kotlin.math.*

/** Level 37: Sublimity. Everything specific to this level lives here: definition, maze, textures, flicker, noclip links. */
object Level37Sublimity : LevelSpec {
    override val def = LevelDef(37, "level.level_37", "level.sublimity", "level.warm_tiled_halls_and_still_water", "menu.none", 0, 0, 5, 0.55, 0.12, 0.006, intArrayOf(236, 250, 256), 0x6FD8E8, safe = true, danger = 1)
    override val noclip = intArrayOf(75, 5, 0, 11)
    override val flicker = doubleArrayOf(0.02, 0.05, 0.05)
    override val water = 1
    override val zones = true

    private const val PATCH = 64
    /** The middle of the dark patch in the stretch of map around (x, y), or null when that stretch has none. */
    private fun patch(sx: Int, sy: Int): IntArray? =
        if (h(sx, sy, 3795) >= 0.55 && !(sx == 0 && sy == 0)) null
        else intArrayOf(sx * PATCH + 16 + (h(sx, sy, 3796) * 32).toInt(), sy * PATCH + 16 + (h(sx, sy, 3797) * 32).toInt())
    private fun fromPatch(x: Double, y: Double): Double {
        val p = patch(Math.floorDiv(floor(x).toInt(), PATCH), Math.floorDiv(floor(y).toInt(), PATCH)) ?: return 1e9
        return hypot(p[0] + 0.5 - x, p[1] + 0.5 - y)
    }
    /** True in the black middle of a dark patch: going there takes you to Level 378. */
    fun inDarkWater(x: Double, y: Double) = fromPatch(x, y) < 3.0
    override fun darkness(x: Int, y: Int): Double { val d = fromPatch(x + 0.5, y + 0.5); return if (d < 6) 0.05 else if (d < 11) 0.4 else 1.0 }

    override fun wall(x: Int, y: Int): Boolean { // Poolrooms: bright halls, columns, wide archways
        if (Math.floorMod(x, 7) == 0 && Math.floorMod(y, 7) == 0) return true
        val bx = Math.floorDiv(x, 14); val by = Math.floorDiv(y, 14)
        val lx = Math.floorMod(x, 14); val ly = Math.floorMod(y, 14)
        val gv = 2 + (h(bx, by, 62) * 4).toInt(); val gh = 2 + (h(bx, by, 64) * 4).toInt()
        if (lx == 0 && h(bx, by, 61) < 0.6 && ly !in gv..gv + 5) return true
        if (ly == 0 && h(bx, by, 63) < 0.6 && lx !in gh..gh + 5) return true
        return false
    }

    override fun textures(t: TexSet) = t.paint { x, y, i -> // Poolrooms: glazed tile, blue band, still water, skylights
        var r = 226.0; var g = 233.0; var b = 236.0
        var f = 0.95 + 0.1 * h(x, y, 101)
        if (x % 16 == 0 || y % 16 == 0) { r = 186.0; g = 198.0; b = 204.0 }
        if (y in 44..52) { r = 64.0; g = 156.0; b = 196.0; f = 0.95 + 0.1 * h(x, y, 102); if (x % 16 == 0 || y % 16 == 0) f *= 0.8 }
        if (y >= 58) { r = 96.0; g = 150.0; b = 176.0 }
        wall[i] = c(r, g, b, f)
        var wr = 70.0; var wg = 170.0; var wb = 205.0
        if (x % 16 == 0 || y % 16 == 0) { wr = 40.0; wg = 120.0; wb = 150.0 }
        floor[i] = c(wr, wg, wb, 0.9 + 0.2 * h(x, y, 103))
        ceil[i] = c(232.0, 238.0, 240.0, (0.95 + 0.1 * h(x, y, 104)) * (if (x % 32 < 2 || y % 32 < 2) 0.85 else 1.0))
        panel[i] = if (x < 4 || x > 59 || y < 4 || y > 59) pack(200, 210, 214) else pack(246, 253, 255)
    }
}
