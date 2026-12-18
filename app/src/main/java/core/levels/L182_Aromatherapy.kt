package com.backrooms.game
// L182_Aromatherapy.kt - Level 182: Aromatherapy. Shared by desktop and Android (pure Kotlin/JVM, no AWT/Android imports).
import kotlin.math.*

/** Level 182: Aromatherapy. A greenhouse the size of a town inside an enormous forest. Five sections in a row, west to east: the Entrance, the Outdoor Section (lawn and pond),
 *  the Floral Section, the Tropical Section and the Fungi Section, where the Mykitan grow: yellow (spores that harm), blue (hallucinogenic) and red (they heal).
 *  Ways out: the exit door (Level 4), the seedling in the Floral Section (Level 23), the wishing well (Level 37) and, far out in the forest, a survey post (Level 165). */
object Level182Aromatherapy : LevelSpec {
    override val def = LevelDef(182, "level.level_182", "level.aromatherapy", "level.a_greenhouse_the_size_of_a_town_in", "level.mykitan", 0, 0, 8, 1.1, 0.0, 0.0006,
        intArrayOf(255, 250, 235), 0x9CE07A, safe = true, danger = 2)
    override val noclip = intArrayOf(4, 23, 37, 165)                          // the exit door, the seedling, the well, the survey post in the forest
    override val noclipCells = listOf(intArrayOf(20, 40), intArrayOf(140, 14), intArrayOf(86, 0), intArrayOf(380, 0))
    override val flicker = doubleArrayOf(0.0, 0.0, 1.0)
    override val world: OpenWorld? = Greenhouse
    override val spawn = doubleArrayOf(8.5, 0.5)
    override fun ambient(x: Double, y: Double) = "level_182_" + Greenhouse.area(Math.floor(x).toInt(), Math.floor(y).toInt())
    override fun wall(x: Int, y: Int) = Greenhouse.wall(x, y)
    override fun textures(t: TexSet) = t.paint { x, y, i ->
        val v = (60 + 150 * hf(x, y, 1820)).toInt(); floor[i] = pack(v, v, v); wall[i] = pack(40, 120, 60); ceil[i] = pack(160, 220, 200); panel[i] = pack(255, 255, 255)
    }
}

object Greenhouse : OpenWorld {
    override val bakeFrom: Double? get() = 1.2
    override val gpuMesh: Boolean get() = true
    override val skyW = 2048
    override val skyH = 256
    override val sun = Sun(Math.toRadians(140.0), Math.toRadians(36.0), pack(255, 236, 190), shafts = 0.55, dust = 1.0)      // light through the glass; dust: pollen and spores
    override val haze = pack(214, 232, 200)
    override val hazeK = 0.00055

    private const val K_OPEN = 0; private const val K_GLASS = 1; private const val K_EXIT = 2; private const val K_FTREE = 3; private const val K_GTREE = 4; private const val K_PALM = 5
    private const val K_HEDGE = 6; private const val K_TRELLIS = 7; private const val K_BENCH = 8; private const val K_POT = 9; private const val K_STONE = 10; private const val K_WELL = 11
    private const val K_SEEDLING = 12; private const val K_MYK_Y = 13; private const val K_MYK_B = 14; private const val K_MYK_R = 15; private const val K_POST = 16

    private const val X1 = 300; private const val Y0 = -40; private const val Y1 = 40
    private fun inside(x: Int, y: Int) = x in 0..X1 && y in Y0..Y1
    /** The area for the ambient sound: forest, entrance, outdoor, floral, tropical or fungi. */
    fun area(x: Int, y: Int) = if (!inside(x, y)) "forest" else arrayOf("entrance", "outdoor", "floral", "tropical", "fungi")[section(x)]
    /** 0 Entrance, 1 Outdoor, 2 Floral, 3 Tropical, 4 Fungi (x only). */
    private fun section(x: Int) = if (x < 40) 0 else if (x < 110) 1 else if (x < 170) 2 else if (x < 240) 3 else 4
    private fun partition(x: Int) = x == 40 || x == 110 || x == 170 || x == 240

    private fun kindAt(x: Int, y: Int): Int {
        if (x == 380 && y == 0) return K_POST
        if (!inside(x, y)) return forest(x, y)
        if (x == 20 && y == Y1) return K_EXIT
        if (x == 0 || x == X1 || y == Y0 || y == Y1) return if (x == 0 && abs(y) <= 1) K_OPEN else K_GLASS     // the glass walls, and the entrance door
        if (partition(x)) return if (abs(y) <= 1) K_OPEN else K_GLASS                                           // glass between the sections, a doorway in each
        if (abs(y) <= 1) return if (x == 86 && y == 0) K_WELL else K_OPEN                                         // the aisle down the middle stays clear
        val r = hf(x, y, 1830)
        return when (section(x)) {
            0 -> if (abs(y) == 8 && x % 4 != 3 && x in 8..32) K_BENCH else if ((x == 4 || x == 36) && abs(y) % 12 == 4) K_POT else K_OPEN
            1 -> { val d = hypot(x - 70.0, y.toDouble())
                if (d in 8.0..9.5 && r < 0.55) K_STONE else if (d < 8.0 || (abs(y) < 4 && x != 86)) K_OPEN else if (r < 0.014) K_GTREE else K_OPEN }
            2 -> if (x == 140 && y == 14) K_SEEDLING else if (x % 24 == 0 && y % 10 == 0) K_TRELLIS else if (x % 6 == 0 && abs(y) % 8 in 2..5 && r < 0.7) K_HEDGE else K_OPEN
            3 -> if (r < 0.09) K_PALM else if (r < 0.19) K_HEDGE else K_OPEN
            else -> if (r < 0.045) { val c = hf(x, y, 1831); if (c < 0.34) K_MYK_Y else if (c < 0.67) K_MYK_B else K_MYK_R } else K_OPEN
        }
    }

    private fun forest(x: Int, y: Int): Int {
        if (x < 0 && abs(y) <= 2) return K_OPEN                                                                  // the path to the entrance door
        if (abs(y) <= 3 && x in 301..390) return K_OPEN                                                           // the way round to the survey post
        if (abs(x - 380) <= 3 && abs(y) <= 3) return K_OPEN
        val n = valueNoiseF(x * 0.05, y * 0.05, 1840)
        return if (hf(x, y, 1841) < 0.16 + 0.3 * n) K_FTREE else K_OPEN
    }
    fun wall(x: Int, y: Int) = kindAt(x, y) != K_OPEN

    override fun height(x: Int, y: Int): Int = when (kindAt(x, y)) {
        K_GLASS, K_EXIT -> 4; K_FTREE -> 8 + (hf(x, y, 1842) * 3).toInt(); K_GTREE -> 5; K_PALM -> 5; K_TRELLIS -> 3; K_WELL -> 2; K_POST -> 3
        K_MYK_Y, K_MYK_B, K_MYK_R -> 3 + (hf(x, y, 1843) * 2).toInt(); else -> 1 }

    override fun style(x: Int, y: Int): Int = when (kindAt(x, y)) {
        K_GLASS -> 0; K_EXIT -> 1; K_FTREE, K_GTREE -> 2; K_PALM -> 3; K_HEDGE -> 4; K_TRELLIS -> 5; K_BENCH -> 6; K_POT -> 7; K_STONE -> 8; K_WELL -> 9; K_SEEDLING -> 10
        K_MYK_Y -> 11; K_MYK_B -> 12; K_MYK_R -> 13; K_POST -> 14; else -> 8 }

    private const val L_GLASS = 0; private const val L_EXIT = 1; private const val L_TRUNK = 2; private const val L_FOLIAGE = 3; private const val L_PALM = 4; private const val L_FRONDS = 5
    private const val L_HEDGE = 6; private const val L_TRELLIS = 7; private const val L_BENCH = 8; private const val L_POT = 9; private const val L_STONE = 10; private const val L_WELL = 11
    private const val L_SEEDLING = 12; private const val L_MYK_Y = 13; private const val L_MYK_B = 14; private const val L_MYK_R = 15; private const val L_POST = 16; private const val L_STEM = 17

    override fun texIndex(style: Int, unit: Int, ht: Int): Int = when (style) {
        0 -> L_GLASS; 1 -> L_EXIT; 2 -> if (unit == 0) L_FOLIAGE else L_TRUNK; 3 -> if (unit == 0) L_FRONDS else L_PALM; 4 -> L_HEDGE; 5 -> L_TRELLIS; 6 -> L_BENCH; 7 -> L_POT
        8 -> L_STONE; 9 -> L_WELL; 10 -> L_SEEDLING; 11 -> if (unit == 0) L_MYK_Y else L_STEM; 12 -> if (unit == 0) L_MYK_B else L_STEM; 13 -> if (unit == 0) L_MYK_R else L_STEM; 14 -> L_POST
        else -> L_STONE }

    /** The Mykitan glow, and the Tropical and Fungi sections are darker. */
    override fun dim(x: Int, y: Int): Double = if (!inside(x, y)) 0.85 else when (section(x)) { 3 -> 0.9; 4 -> 0.72; else -> 1.0 }

    // ---------- the ground ----------
    private fun mix(a: Int, b: Int, t: Double): Int { val u = t.coerceIn(0.0, 1.0)
        return pack((((a shr 16) and 255) * (1 - u) + ((b shr 16) and 255) * u).toInt(), (((a shr 8) and 255) * (1 - u) + ((b shr 8) and 255) * u).toInt(), ((a and 255) * (1 - u) + (b and 255) * u).toInt()) }
    private fun shade(c: Int, f: Double) = pack(min(255, (((c shr 16) and 255) * f).toInt()), min(255, (((c shr 8) and 255) * f).toInt()), min(255, ((c and 255) * f).toInt()))

    override fun ground(wx: Double, wy: Double, ix: Int, iy: Int, base: Int): Int {
        val n = 0.92 + 0.16 * ((base and 255) / 255.0)
        if (!inside(ix, iy)) { val k = valueNoiseF(wx * 0.07, wy * 0.07, 1850); return shade(mix(pack(34, 78, 38), pack(88, 100, 44), k * 0.6 + 0.3 * hf(ix, iy, 1851)), n) }   // forest floor
        val fx = wx - ix; val fy = wy - iy; val r = hf(ix, iy, 1852)
        return when (section(ix)) {
            0 -> shade(if ((ix + iy) % 2 == 0) pack(236, 238, 226) else pack(190, 204, 188), n)
            1 -> { val d = hypot(wx - 70.0, wy)
                if (d < 8.0) { val rip = 0.5 + 0.5 * sin(d * 2.4 + wx * 0.3); shade(mix(pack(60, 140, 190), pack(150, 210, 230), rip * 0.5), n) }
                else if (abs(iy) <= 2 || (abs(wx - 86.0) < 3.0 && abs(wy) < 3.0)) shade(pack(204, 192, 170), n * (0.9 + 0.2 * r))                                  // gravel path
                else shade(mix(pack(80, 166, 66), pack(132, 212, 84), valueNoiseF(wx * 0.06, wy * 0.06, 1853)), n) }
            2 -> { val bed = ix % 6 in 1..4 && abs(iy) % 8 in 2..5
                if (bed) { val col = when ((hf(ix / 6, iy / 8, 1854) * 5).toInt()) { 0 -> pack(255, 120, 180); 1 -> pack(190, 120, 255); 2 -> pack(255, 214, 70); 3 -> pack(255, 150, 70); else -> pack(250, 250, 255) }
                    val dot = (fx - 0.5) * (fx - 0.5) + (fy - 0.5) * (fy - 0.5) < 0.12
                    if (dot && r < 0.7) shade(col, n) else shade(pack(70, 52, 40), n) }
                else shade(pack(212, 204, 190), n * (0.92 + 0.12 * r)) }
            3 -> shade(mix(pack(40, 64, 30), pack(78, 104, 46), valueNoiseF(wx * 0.1, wy * 0.1, 1855)), n)
            else -> { val spore = r < 0.03 && (fx - 0.5) * (fx - 0.5) + (fy - 0.5) * (fy - 0.5) < 0.04
                if (spore) pack(if (hf(ix, iy, 1856) < 0.5) 180 else 120, 255, 220) else shade(mix(pack(48, 34, 58), pack(86, 56, 70), valueNoiseF(wx * 0.09, wy * 0.09, 1857)), n) }
        }
    }

    // ---------- the wall textures ----------
    private fun tex(f: (Int, Int) -> Int) = IntArray(4096) { j -> f(j % 64, j / 64) }
    private fun mirrored(f: (Int, Int) -> Int) = IntArray(4096) { j -> f(63 - j % 64, j / 64) }   // the wall renderers mirror every texture; writing is drawn mirrored
    private fun lit(r: Int, g: Int, b: Int) = (pack(r, g, b) and 0xFFFFFF) or (0xFE shl 24)
    private val GLYPHS = mapOf('E' to "11111 10000 10000 11110 10000 10000 11111", 'X' to "10001 10001 01010 00100 01010 10001 10001", 'I' to "01110 00100 00100 00100 00100 00100 01110", 'T' to "11111 00100 00100 00100 00100 00100 00100")

    private fun exitSign(): IntArray {
        val s = "EXIT"; val gw = 10; val gap = 2; val total = s.length * gw + (s.length - 1) * gap; val x0 = 32 - total / 2; val y0 = 14
        fun on(x: Int, y: Int): Boolean { if (x < x0 || y < y0 || y >= y0 + 14) return false; val i = (x - x0) / (gw + gap); if (i >= s.length || (x - x0) % (gw + gap) >= gw) return false
            return GLYPHS.getValue(s[i]).split(" ")[(y - y0) / 2][((x - x0) % (gw + gap)) / 2] == '1' }
        return mirrored { x, y -> if (x < 4 || x > 59 || y < 4 || y > 59) pack(236, 240, 236)
            else if (y in 10..32 && on(x, y)) lit(255, 255, 255) else if (y in 8..34) lit(20, 150, 70) else pack((120 + 40 * hf(x, y, 1860)).toInt(), (160 + 40 * hf(x, y, 1861)).toInt(), 150) }
    }

    override val tex: Array<IntArray> by lazy {
        arrayOf(
            tex { x, y -> if (x < 3 || x > 60 || y < 3 || y > 60 || x in 30..33 || y in 30..33) pack(240, 246, 240) else { val st = if ((x + y * 2) % 29 < 4) 1.12 else 1.0; val s = 0.9 + 0.2 * hf(x, y, 1862); pack(min(255, (176 * s * st).toInt()), min(255, (228 * s * st).toInt()), min(255, (206 * s * st).toInt())) } },   // glass
            exitSign(),
            tex { x, y -> val f = (0.8 + 0.4 * hf(x / 3, y, 1863)) * (if (x % 11 < 2) 0.7 else 1.0); pack((92 * f).toInt(), (68 * f).toInt(), (50 * f).toInt()) },                                            // forest trunk
            tex { x, y -> val blob = valueNoiseF(x / 6.0, y / 6.0, 1864); val f = 0.55 + 0.7 * blob; if (hf(x, y, 1865) < 0.03) pack(220, 255, 170) else pack((30 * f).toInt(), (118 * f).toInt(), (44 * f).toInt()) },   // foliage
            tex { x, y -> val f = 0.7 + 0.5 * hf(x / 2, y, 1866) * (if (y % 7 == 0) 0.7 else 1.0); pack((128 * f).toInt(), (104 * f).toInt(), (70 * f).toInt()) },                                           // palm trunk
            tex { x, y -> val rib = abs(((x + y / 2) % 12) - 6); val f = 0.6 + 0.5 * hf(x, y / 2, 1867); pack((24 * f + rib * 2).toInt(), min(255, ((140 + rib * 8) * f).toInt()), min(255, ((70 + rib * 4) * f).toInt())) },   // fronds
            tex { x, y -> val blob = valueNoiseF(x / 5.0, y / 5.0, 1868); val f = 0.7 + 0.6 * blob; if (hf(x, y, 1869) < 0.04) pack(255, 150, 200) else pack((46 * f).toInt(), (150 * f).toInt(), (54 * f).toInt()) },   // hedge
            tex { x, y -> val lat = (x % 8 < 2) || (y % 8 < 2) || ((x + y) % 16 < 2); if (lat) pack(244, 244, 238) else if (hf(x / 4, y / 4, 1870) < 0.45) pack(255, (110 + 80 * hf(x, y, 1871)).toInt(), 190) else pack(70, 130, 70) },   // trellis
            tex { x, y -> val slat = y % 9 < 2; val f = 0.8 + 0.4 * hf(x / 12, y, 1872); if (slat) pack(60, 40, 28) else pack((176 * f).toInt(), (126 * f).toInt(), (84 * f).toInt()) },                    // bench
            tex { x, y -> if (y < 20) { val blob = valueNoiseF(x / 4.0, y / 4.0, 1873); pack((40 + 40 * blob).toInt(), (150 + 60 * blob).toInt(), 56) } else { val f = 0.85 + 0.3 * hf(x, y / 3, 1874); pack((196 * f).toInt(), (96 * f).toInt(), (64 * f).toInt()) } },   // pot
            tex { x, y -> val f = 0.6 + 0.6 * hf(x / 3, y / 3, 1875); val moss = hf(x / 5, y / 5, 1876) > 0.78; if (moss) pack((60 * f).toInt(), (130 * f).toInt(), (60 * f).toInt()) else pack((150 * f).toInt(), (148 * f).toInt(), (142 * f).toInt()) },   // stone
            tex { x, y -> val brick = (y % 12 == 0) || ((x + (y / 12) * 6) % 16 == 0); val f = 0.6 + 0.5 * hf(x, y, 1877); if (brick) pack(70, 66, 60) else pack((156 * f).toInt(), (150 * f).toInt(), (140 * f).toInt()) },   // well
            tex { x, y -> val d = hypot(x - 32.0, y - 40.0); if (abs(x - 32) < 2 && y > 30) lit(120, 255, 120) else if (hypot(x - 22.0, y - 30.0) < 10 || hypot(x - 42.0, y - 28.0) < 10) lit(150, 255, 140) else if (d < 30) pack(60, 120, 50) else pack(70, 52, 40) },   // seedling
            tex { x, y -> val spot = hf(x / 4, y / 4, 1878) < 0.3; if (spot) lit(250, 240, 90) else lit(200, 230, 60) },                                                                                      // Mykitan, yellow
            tex { x, y -> val spot = hf(x / 4, y / 4, 1879) < 0.3; if (spot) lit(150, 220, 255) else lit(60, 130, 255) },                                                                                      // Mykitan, blue
            tex { x, y -> val spot = hf(x / 4, y / 4, 1880) < 0.3; if (spot) lit(255, 190, 200) else lit(255, 70, 100) },                                                                                      // Mykitan, red
            tex { x, y -> val board = y in 6..28; val f = 0.8 + 0.4 * hf(x / 10, y / 4, 1881); if (board) { if (abs(x - 50) + abs(y - 17) < 10) pack(240, 236, 220) else pack((170 * f).toInt(), (128 * f).toInt(), (80 * f).toInt()) } else pack((110 * f).toInt(), (80 * f).toInt(), (52 * f).toInt()) },   // survey post
            tex { x, y -> val f = 0.85 + 0.3 * hf(x / 2, y, 1882) * (if (x % 7 == 0) 0.8 else 1.0); pack((238 * f).toInt().coerceAtMost(255), (232 * f).toInt().coerceAtMost(255), (210 * f).toInt().coerceAtMost(255)) })     // mushroom stem
    }

    // ---------- the sky ----------
    override val sky: IntArray by lazy {
        val w = skyW; val hh = skyH; val s = IntArray(w * hh)
        fun lerp(a: Int, b: Int, t: Double) = (a + (b - a) * t.coerceIn(0.0, 1.0)).toInt()
        java.util.stream.IntStream.range(0, hh).parallel().forEach { v ->
            val e = v / (hh - 1.0)
            for (u in 0 until w) {
                var r = lerp(246, 96, sqrt(e)); var g = lerp(240, 172, sqrt(e)); var b = lerp(206, 214, sqrt(e))
                val cl = valueNoiseF(u / 120.0, v / 14.0, 1890)
                if (cl > 0.6 && e in 0.05..0.6) { val k = ((cl - 0.6) / 0.15).coerceIn(0.0, 1.0) * 0.6; r = lerp(r, 255, k); g = lerp(g, 252, k); b = lerp(b, 240, k) }
                s[v * w + u] = pack(r, g, b)
            }
        }
        for (u in 0 until w) { val ht = (5 + 9 * valueNoiseF(u / 50.0, 0.5, 1891) + 5 * valueNoiseF(u / 14.0, 0.5, 1892)).toInt()                       // the forest on the horizon
            for (v in 0 until min(ht, hh)) s[v * w + u] = pack(34 + v, 92 + v * 2, 52) }
        s
    }
    override fun extraSprites(x: Double, y: Double, out: MutableList<DoubleArray>) {}
}
