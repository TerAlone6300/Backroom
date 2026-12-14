package com.backrooms.game
// L23_PetrifiedGarden.kt - Level 23: The Petrified Garden. Shared by desktop and Android (pure Kotlin/JVM, no AWT/Android imports).
import kotlin.math.*

/** Level 23: The Petrified Garden. The inside of a planet-sized tree: winding tunnels, big caverns, and Glow Rooms lit by the bioluminescent Gardener's Sorries. Ruins stand in the caverns.
 *  Ways out: the seedling (Level 182), the central reservoir (Level 37), the roots that lead on (Level 75) and a hollow trunk (Level 1). */
object Level23PetrifiedGarden : LevelSpec {
    override val def = LevelDef(23, "level.level_23", "level.the_petrified_garden", "level.the_inside_of_a_planet_sized_tree", "level.volpes_hounds_smilers_death_rats", 1, 3, 4, 0.62, 0.30, 0.012,
        intArrayOf(205, 255, 225), 0x6CFFB0, danger = 3)
    override val noclip = intArrayOf(182, 37, 75, 1)
    override val flicker = doubleArrayOf(0.0, 0.05, 0.10)
    override val zones: Boolean get() = true

    private fun cavern(x: Int, y: Int) = valueNoiseF(x * 0.028, y * 0.028 + 90.0, 2303) > 0.70
    private const val R = 44                                  // ruins: a site every 44 x 44 cells, built only where the site lies in a cavern
    private fun ruinX(cx: Int, cy: Int) = cx * R + 6 + (hf(cx, cy, 2311) * 12).toInt()
    private fun ruinY(cx: Int, cy: Int) = cy * R + 6 + (hf(cx, cy, 2312) * 12).toInt()

    override fun wall(x: Int, y: Int): Boolean {
        if (x * x + y * y < 20) return false                                                     // the chamber you arrive in
        if (cavern(x, y)) {
            val cx = Math.floorDiv(x, R); val cy = Math.floorDiv(y, R)
            if (hf(cx, cy, 2310) < 0.55) {                                                       // a ruin: a ring of walls with two doorways, wrecked in places
                val rx = ruinX(cx, cy); val ry = ruinY(cx, cy); val lx = x - rx; val ly = y - ry
                if (lx in 0..10 && ly in 0..8 && cavern(rx + 5, ry + 4)) {
                    if (lx == 0 || lx == 10 || ly == 0 || ly == 8) return !((lx == 5 && (ly == 0 || ly == 8)) || (ly == 4 && (lx == 0 || lx == 10)) || hf(x, y, 2313) < 0.15)
                    return lx == 5 && ly == 4                                                    // an altar in the middle
                }
            }
            return hf(x, y, 2304) < 0.05                                                         // root pillars
        }
        val n1 = valueNoiseF(x * 0.06, y * 0.06, 2301); val n2 = valueNoiseF(x * 0.045 + 40.0, y * 0.045 - 20.0, 2302)
        return !(abs(n1 - 0.5) < 0.07 || abs(n2 - 0.5) < 0.06)                                   // tunnels follow the ridges of two noise fields
    }

    /** Glow Rooms (the caverns) are lit; the tunnels are dim. */
    override fun darkness(x: Int, y: Int): Double = if (cavern(x, y)) 1.0 else 0.7

    override fun textures(t: TexSet) = t.paint { x, y, i ->
        val ridge = 0.78 + 0.3 * sin(x * 0.55 + 3.0 * valueNoiseF(x / 9.0, y / 14.0, 2320))          // wall: bark, petrified and pale
        val f = ridge * (0.85 + 0.3 * hf(x / 2, y, 2321))
        val crystal = hf(x, y, 2322) < 0.012
        wall[i] = if (crystal) pack(190, 235, 210) else pack((138 * f).toInt(), (112 * f).toInt(), (88 * f).toInt())
        val root = (x * 3 + y * 7) % 31 < 2                                                         // floor: stone with roots through it
        val fl = 0.8 + 0.4 * hf(x, y, 2323)
        floor[i] = if (root) pack(46, 32, 24) else if (valueNoiseF(x / 7.0, y / 7.0, 2324) > 0.72) pack(34, 92, 72) else pack((98 * fl).toInt(), (92 * fl).toInt(), (84 * fl).toInt())
        ceil[i] = if (x % 11 < 2 && y > 8) pack(70, 54, 40) else pack((36 * (0.8 + 0.4 * hf(x, y, 2325))).toInt(), (30 * (0.8 + 0.4 * hf(x, y, 2326))).toInt(), 26)
        val d = hypot(x - 32.0, y - 32.0)                                                           // lamp: a bloom of Sorries
        val spot = hf(x / 3, y / 3, 2327) < 0.22
        panel[i] = if (d > 29) pack(20, 60, 50) else if (spot) pack(230, 255, 230) else pack(120, 255, 190)
    }
}
