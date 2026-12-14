package com.backrooms.game
// L165_LyingBliss.kt - Level 165: Lying Bliss. Shared by desktop and Android (pure Kotlin/JVM, no AWT/Android imports).
import kotlin.math.*

/** Level 165: Lying Bliss. Endless bright green hills under a blue sky: what the grass wants you to see. The ground has the odd dead patch and the trunks are too pale, if you look.
 *  Four landmarks stand near the arrival point and are the way out: a greenhouse (Level 182), a barn (Level 1), a silo (Level 37) and a road sign (Level 11). */
object Level165LyingBliss : LevelSpec {
    override val def = LevelDef(165, "level.level_165", "level.lying_bliss", "level.endless_green_hills_under_a_blue_sky", "level.the_vegetation", 0, 0, 8, 1.15, 0.0, 0.0004,
        intArrayOf(255, 252, 240), 0x7CE05A, danger = 3)
    override val noclip = intArrayOf(182, 1, 37, 11)                       // greenhouse, barn, silo, road sign
    override val noclipCells = listOf(intArrayOf(38, 12), intArrayOf(-32, 18), intArrayOf(-19, 20), intArrayOf(6, -42))
    override val flicker = doubleArrayOf(0.0, 0.0, 1.0)
    override val world: OpenWorld? = Bliss
    override val spawn = doubleArrayOf(0.5, 0.5)
    override fun wall(x: Int, y: Int) = Bliss.wall(x, y)
    override fun textures(t: TexSet) = t.paint { x, y, i ->
        val v = (60 + 150 * hf(x, y, 3090)).toInt(); floor[i] = pack(v, v, v); wall[i] = pack(40, 120, 40); ceil[i] = pack(120, 180, 255); panel[i] = pack(255, 255, 255)
    }
}

object Bliss : OpenWorld {
    override val bakeFrom: Double? get() = 1.2
    override val gpuMesh: Boolean get() = true
    override val skyW = 2048
    override val skyH = 256
    override val sun = Sun(Math.toRadians(50.0), Math.toRadians(58.0), pack(255, 248, 225), shafts = 0.12, dust = 0.9)   // dust: the pollen, and whatever else the grass lets go of
    override val haze = pack(206, 228, 255)
    override val hazeK = 0.00035

    private const val K_OPEN = 0; private const val K_TREE = 1; private const val K_BUSH = 2; private const val K_STONE = 3; private const val K_GLASS = 4
    private const val K_BARN = 5; private const val K_BARNDOOR = 6; private const val K_SILO = 7; private const val K_SIGN = 8; private const val K_PLANTER = 9

    // ---------- the landmarks ----------
    private fun inRect(x: Int, y: Int, x0: Int, y0: Int, x1: Int, y1: Int) = x in x0..x1 && y in y0..y1
    private fun landmark(x: Int, y: Int): Int {
        // greenhouse: x 28..38, y 8..15, a door in the west wall, planters inside, the way out in the east wall
        if (inRect(x, y, 28, 8, 38, 15)) {
            if (x == 38 && y == 12) return K_GLASS
            if (x == 28 && (y == 11 || y == 12)) return K_OPEN
            if (x == 28 || x == 38 || y == 8 || y == 15) return K_GLASS
            return if ((y == 10 || y == 13) && x in 31..35) K_PLANTER else K_OPEN
        }
        // barn: x -38..-26, y 18..26, a gap in the south wall, the big door in the north wall
        if (inRect(x, y, -38, 18, -26, 26)) {
            if (x == -32 && y == 18) return K_BARNDOOR
            if (y == 26 && (x == -32 || x == -31)) return K_OPEN
            return if (x == -38 || x == -26 || y == 18 || y == 26) K_BARN else K_OPEN
        }
        if (inRect(x, y, -20, 20, -18, 22)) return K_SILO                                  // silo
        if (x == 6 && y == -42) return K_SIGN                                              // the road sign
        return -1
    }
    private fun onRoad(y: Int) = y in -48..-44
    private fun nearLandmark(x: Int, y: Int) = inRect(x, y, 20, 2, 46, 22) || inRect(x, y, -46, 10, -12, 34) || inRect(x, y, -16, -52, 24, -36)

    private fun kindAt(x: Int, y: Int): Int {
        val l = landmark(x, y); if (l >= 0) return l
        if (nearLandmark(x, y) || onRoad(y) || x * x + y * y < 900) return K_OPEN
        val n = valueNoiseF(x * 0.045, y * 0.045, 3001)
        val r = hf(x, y, 3002)
        return if (n > 0.70 && r < 0.45) K_TREE else if (r < 0.008) K_BUSH else if (r < 0.0105) K_STONE else K_OPEN
    }
    fun wall(x: Int, y: Int) = kindAt(x, y) != K_OPEN

    override fun height(x: Int, y: Int): Int = when (kindAt(x, y)) {
        K_TREE -> 4 + (hf(x, y, 3003) * 2).toInt(); K_BUSH -> 1; K_STONE -> 1; K_GLASS -> 3; K_BARN, K_BARNDOOR -> 4; K_SILO -> 8; K_SIGN -> 2; K_PLANTER -> 1; else -> 1 }

    override fun style(x: Int, y: Int): Int = when (kindAt(x, y)) {
        K_TREE -> 0; K_BUSH -> 1; K_STONE -> 2; K_GLASS -> 3; K_BARN -> 4; K_BARNDOOR -> 5; K_SILO -> 6; K_SIGN -> 7; K_PLANTER -> 1; else -> 2 }

    private const val L_TRUNK = 0; private const val L_FOLIAGE = 1; private const val L_BUSH = 2; private const val L_STONE = 3; private const val L_GLASS = 4
    private const val L_BARN = 5; private const val L_BARNDOOR = 6; private const val L_SILO = 7; private const val L_SIGN = 8

    override fun texIndex(style: Int, unit: Int, ht: Int): Int = when (style) {
        0 -> if (unit == 0) L_FOLIAGE else L_TRUNK
        1 -> L_BUSH; 2 -> L_STONE; 3 -> L_GLASS; 4 -> L_BARN; 5 -> L_BARNDOOR; 6 -> L_SILO; 7 -> L_SIGN
        else -> L_STONE }

    // ---------- the ground: the lie ----------
    private fun mix(a: Int, b: Int, t: Double): Int { val u = t.coerceIn(0.0, 1.0)
        return pack((((a shr 16) and 255) * (1 - u) + ((b shr 16) and 255) * u).toInt(), (((a shr 8) and 255) * (1 - u) + ((b shr 8) and 255) * u).toInt(), ((a and 255) * (1 - u) + (b and 255) * u).toInt()) }
    private fun shade(c: Int, f: Double) = pack(min(255, (((c shr 16) and 255) * f).toInt()), min(255, (((c shr 8) and 255) * f).toInt()), min(255, ((c and 255) * f).toInt()))

    override fun ground(wx: Double, wy: Double, ix: Int, iy: Int, base: Int): Int {
        val n = 0.92 + 0.16 * ((base and 255) / 255.0)
        if (onRoad(iy)) { val dash = iy == -46 && (ix shr 1) % 2 == 0 && wy - iy in 0.35..0.65
            return if (dash) pack(240, 210, 70) else shade(pack(70, 70, 78), n) }
        if (inRect(ix, iy, 28, 8, 38, 15)) return shade(if ((ix + iy) % 2 == 0) pack(226, 230, 214) else pack(196, 206, 190), n)    // greenhouse floor
        if (inRect(ix, iy, -38, 18, -26, 26)) return shade(pack(214, 184, 96), n * (0.9 + 0.2 * hf(ix, iy, 3020)))                  // hay
        val big = valueNoiseF(wx * 0.012, wy * 0.012, 3010); val mid = valueNoiseF(wx * 0.05, wy * 0.05, 3011)
        var c = mix(pack(54, 150, 52), pack(128, 224, 80), 0.25 + 0.55 * big + 0.25 * (mid - 0.5))                                  // rolling hills of light and shade
        c = shade(c, n * (0.94 + 0.12 * mid))
        val fx = wx - ix; val fy = wy - iy
        val r = hf(ix, iy, 3012)
        if (r < 0.05 && (fx - 0.5) * (fx - 0.5) + (fy - 0.5) * (fy - 0.5) < 0.035) {                                                  // flowers
            c = when ((hf(ix, iy, 3014) * 4).toInt()) { 0 -> pack(255, 255, 250); 1 -> pack(255, 226, 80); 2 -> pack(255, 140, 190); else -> pack(160, 190, 255) } }
        if (hf(ix, iy, 3013) < 0.012) c = shade(pack(176, 172, 152), n)                                                               // a dead patch the grass has not covered
        return c
    }

    // ---------- the wall textures ----------
    private fun tex(f: (Int, Int) -> Int) = IntArray(4096) { j -> f(j % 64, j / 64) }
    override val tex: Array<IntArray> by lazy {
        arrayOf(
            tex { x, y -> val f = 0.85 + 0.3 * hf(x / 3, y, 3030); val ring = if (x % 9 < 2) 0.8 else 1.0; pack((206 * f * ring).toInt().coerceAtMost(255), (200 * f * ring).toInt().coerceAtMost(255), (186 * f * ring).toInt().coerceAtMost(255)) },   // trunk: too pale, like bone
            tex { x, y -> val blob = valueNoiseF(x / 6.0, y / 6.0, 3031); val f = 0.7 + 0.6 * blob; val hl = hf(x, y, 3032) < 0.04
                if (hl) pack(210, 255, 150) else pack((44 * f).toInt(), (170 * f).toInt().coerceAtMost(255), (48 * f).toInt()) },                                                                                                   // foliage
            tex { x, y -> val blob = valueNoiseF(x / 5.0, y / 5.0, 3033); val f = 0.7 + 0.6 * blob; if (hf(x, y, 3034) < 0.025) pack(255, 90, 110) else pack((56 * f).toInt(), (178 * f).toInt().coerceAtMost(255), (60 * f).toInt()) },   // bush with berries
            tex { x, y -> val f = 0.6 + 0.6 * hf(x / 2, y / 2, 3035); val crack = (x * 3 + y * 5) % 37 < 2; if (crack) pack(60, 60, 60) else pack((148 * f).toInt(), (146 * f).toInt(), (140 * f).toInt()) },                        // grey stone
            tex { x, y -> if (x < 3 || x > 60 || y < 3 || y > 60 || x in 30..33 || y in 30..33) pack(236, 240, 236) else { val s = 0.9 + 0.2 * hf(x, y, 3036); pack((190 * s).toInt(), (232 * s).toInt().coerceAtMost(255), (226 * s).toInt().coerceAtMost(255)) } },   // glass panes
            tex { x, y -> val board = x % 8 == 0; val f = 0.8 + 0.4 * hf(x / 8, y / 12, 3037); if (board) pack(96, 28, 24) else pack((176 * f).toInt(), (44 * f).toInt(), (36 * f).toInt()) },                                   // barn planks
            tex { x, y -> val frame = x < 5 || x > 58 || y < 5 || y > 58; val cross = abs(x - y) < 3 || abs(x + y - 63) < 3
                if (frame || cross) pack(244, 236, 226) else { val f = 0.85 + 0.3 * hf(x / 8, y, 3038); pack((170 * f).toInt(), (40 * f).toInt(), (34 * f).toInt()) } },                                                        // barn door
            tex { x, y -> val rib = if (x % 8 < 2) 0.75 else 1.0; val f = (0.9 + 0.2 * hf(x, y / 4, 3039)) * rib; pack((178 * f).toInt(), (190 * f).toInt(), (204 * f).toInt()) },                                                 // silo
            tex { x, y -> if (y < 34) { val border = x < 3 || x > 60 || y < 3 || y > 30; if (border || (y in 14..18 && x in 12..48) || (abs(x - 50) + abs(y - 16) in 6..9 && x in 40..52)) pack(250, 250, 250) else pack(30, 90, 190) }
                else if (x in 29..34) pack(120, 90, 60) else pack(150, 210, 120) })                                                                                                                                      // road sign
    }

    // ---------- the sky ----------
    override val sky: IntArray by lazy {
        val w = skyW; val hh = skyH; val s = IntArray(w * hh)
        fun lerp(a: Int, b: Int, t: Double) = (a + (b - a) * t.coerceIn(0.0, 1.0)).toInt()
        java.util.stream.IntStream.range(0, hh).parallel().forEach { v ->
            val e = v / (hh - 1.0)
            for (u in 0 until w) {
                var r = lerp(196, 40, sqrt(e)); var g = lerp(228, 112, sqrt(e)); var b = lerp(255, 232, sqrt(e))
                val cl = valueNoiseF(u / 90.0, v / 16.0, 3050) * 0.6 + valueNoiseF(u / 36.0, v / 7.0, 3051) * 0.4                      // puffy clouds
                if (cl > 0.56 && e in 0.05..0.7) { val k = ((cl - 0.56) / 0.12).coerceIn(0.0, 1.0); val lit = 0.88 + 0.12 * (1.0 - e)
                    r = lerp(r, (255 * lit).toInt(), k); g = lerp(g, (255 * lit).toInt(), k); b = lerp(b, 255, k) }
                s[v * w + u] = pack(r, g, b)
            }
        }
        for (u in 0 until w) {                                                                                                     // far hills on the horizon, two layers of them
            val far = (4 + 9 * valueNoiseF(u / 70.0, 0.5, 3052)).toInt(); val near = (2 + 7 * valueNoiseF(u / 38.0, 0.5, 3053)).toInt()
            for (v in 0 until min(far, hh)) s[v * w + u] = pack(130, 200, 128 + v)
            for (v in 0 until min(near, hh)) s[v * w + u] = pack(70 + v * 3, 170 - v, 70)
        }
        s
    }
    override fun extraSprites(x: Double, y: Double, out: MutableList<DoubleArray>) {}
}
