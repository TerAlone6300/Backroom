package com.backrooms.game
// L201_Aesthetic.kt - Level 201: A E S T H E T I C. Shared by desktop and Android (pure Kotlin/JVM, no AWT/Android imports).
import kotlin.math.*

/** Level 201: A E S T H E T I C. A vast vaporwave world under one fixed sky: the sun sets for ever in the east, a pale moon hangs over a neon skyline in the west.
 *  Three areas, in a row from the arrival point eastwards: the Neon City (a metropolis at night, you arrive in its plaza), the Cool Desert (ruins of Greek and
 *  Roman temples) and the Sunset Coast (a beach, a pier and a sea that never darkens). The four not-quite-solid walls are TVs; each shows the number of the level it leads to. */
object Level201Aesthetic : LevelSpec {
    override val def = LevelDef(201, "level.level_201", "level.a_e_s_t_h_e_t_i_c", "level.a_vast_vaporwave_world_ruins_an", "menu.none", 0, 0, 8, 1.2, 0.0, 0.0006,
        intArrayOf(255, 242, 255), 0xFF71CE, danger = 2)
    override val noclip = intArrayOf(0, 11, 37, 182)        // the four TVs: Level 0, the City, the pools and the City of Dusk
    override val noclipCells = listOf(intArrayOf(14, -4), intArrayOf(25, -4), intArrayOf(14, 7), intArrayOf(25, 7))   // the corner pylons of the TV square, one block east of the arrival plaza
    override val flicker = doubleArrayOf(0.0, 0.0, 1.0)     // no lamps: everything glows by itself
    override val world: OpenWorld? = Aesthetic
    override val spawn = doubleArrayOf(0.5, 0.5)
    override fun ambient(x: Double, y: Double) = "level_201_" + arrayOf("city", "desert", "coast")[Aesthetic.zone(Math.floor(x).toInt(), Math.floor(y).toInt())]
    override fun wall(x: Int, y: Int) = Aesthetic.wall(x, y)
    override fun textures(t: TexSet) = t.paint { x, y, i ->
        val v = (70 + 150 * hf(x, y, 2090)).toInt()          // only the grain of this floor texture is used (see Aesthetic.ground)
        floor[i] = pack(v, v, v); wall[i] = pack(40, 20, 80); ceil[i] = pack(120, 80, 200); panel[i] = pack(255, 255, 255)
    }
}

/** The world of Level 201. Zones along x: Neon City (x < 120), Cool Desert (120 .. 420), Sunset Coast (from 420; the sea from about 470). */
object Aesthetic : OpenWorld {
    override val bakeFrom: Double? get() = 1.2
    override val gpuMesh: Boolean get() = true          // no lamps, a painted sky: the voxel meshes draw it as the raycaster does
    override val skyW = 2048
    override val skyH = 256
    override val sun = Sun(0.0, Math.toRadians(7.0), pack(255, 150, 190), shafts = 0.35, dust = 0.25)
    override val haze = pack(190, 120, 214)
    override val hazeK = 0.00032

    private const val P = 18                              // city block pitch: 4 cells of street + a 14 x 14 lot
    private const val K_OPEN = 0; private const val K_TOWER_A = 1; private const val K_TOWER_B = 2; private const val K_SLAB = 3; private const val K_SHOP = 4
    private const val K_PALM = 5; private const val K_PILLAR = 6
    private const val K_COLUMN = 7; private const val K_BROKEN = 8; private const val K_RUIN = 9; private const val K_STATUE = 10; private const val K_OBELISK = 11; private const val K_DRUM = 12
    private const val K_HUT = 13; private const val K_GUARD = 14; private const val K_POST = 15; private const val K_ROCK = 16

    // ---------- where things are ----------
    /** 0 Neon City, 1 Cool Desert, 2 Sunset Coast. */
    fun zone(x: Int, y: Int) = zoneAt(x, y)
    private fun zoneAt(x: Int, y: Int): Int { val xe = x + (hf(Math.floorDiv(y, 7), 0, 2001) * 18).toInt() - 9; return if (xe < 120) 0 else if (xe < 420) 1 else 2 }
    private fun shoreX(y: Int) = 470 + (hf(Math.floorDiv(y, 5), 1, 2002) * 10).toInt()

    /** City block kinds: 0 plaza, 1 tower A, 2 tower B, 3 billboard slab, 4 shops, 5 palm park. The block at the arrival point is always a plaza. */
    private fun blockKind(bx: Int, by: Int): Int {
        if ((bx == 0 && by == 0) || (bx == 1 && by == 0)) return 0           // the arrival plaza and, next to it, the TV square
        val r = hf(bx, by, 2101)
        return if (r < 0.10) 5 else if (r < 0.17) 0 else if (r < 0.41) 1 else if (r < 0.65) 2 else if (r < 0.79) 3 else 4
    }

    private fun cityKind(x: Int, y: Int): Int {
        val lx = Math.floorMod(x + 9, P); val ly = Math.floorMod(y + 9, P)
        if (lx < 5 || ly < 5 || lx > 16 || ly > 16) return K_OPEN       // street and sidewalk
        val bx = Math.floorDiv(x + 9, P); val by = Math.floorDiv(y + 9, P)
        val corner = (lx == 5 || lx == 16) && (ly == 5 || ly == 16)
        return when (blockKind(bx, by)) {
            1, 2 -> if (blockKind(bx, by) == 1) K_TOWER_A else K_TOWER_B
            3 -> if (hf(bx, by, 2102) < 0.5) { if (ly in 10..11) K_SLAB else if (corner) K_PILLAR else K_OPEN } else { if (lx in 10..11) K_SLAB else if (corner) K_PILLAR else K_OPEN }
            4 -> K_SHOP
            5 -> if (corner) K_PILLAR else if ((lx - 5) % 4 == 2 && (ly - 5) % 4 == 2 && hf(x, y, 2103) < 0.8) K_PALM else K_OPEN
            else -> if (corner) K_PILLAR else K_OPEN
        }
    }

    private const val T = 56                              // desert: a temple site every 56 x 56 cells
    private fun templeAt(tx: Int, ty: Int) = hf(tx, ty, 2200) < 0.55
    private fun templeW(tx: Int, ty: Int) = 11 + (hf(tx, ty, 2201) * 3).toInt() * 2
    private fun templeD(tx: Int, ty: Int) = 7 + (hf(tx, ty, 2202) * 2).toInt() * 2
    private fun templeX(tx: Int, ty: Int) = tx * T + 8 + (hf(tx, ty, 2203) * (T - templeW(tx, ty) - 16)).toInt()
    private fun templeY(tx: Int, ty: Int) = ty * T + 8 + (hf(tx, ty, 2204) * (T - templeD(tx, ty) - 16)).toInt()
    private fun inTemple(x: Int, y: Int, margin: Int = 0): Boolean {
        val tx = Math.floorDiv(x, T); val ty = Math.floorDiv(y, T)
        if (!templeAt(tx, ty)) return false
        val lx = x - templeX(tx, ty); val ly = y - templeY(tx, ty)
        return lx >= -margin && ly >= -margin && lx < templeW(tx, ty) + margin && ly < templeD(tx, ty) + margin
    }

    private fun desertKind(x: Int, y: Int): Int {
        val tx = Math.floorDiv(x, T); val ty = Math.floorDiv(y, T)
        if (templeAt(tx, ty)) {
            val w = templeW(tx, ty); val d = templeD(tx, ty); val lx = x - templeX(tx, ty); val ly = y - templeY(tx, ty)
            if (lx in 0 until w && ly in 0 until d) {
                val edgeX = lx == 0 || lx == w - 1; val edgeY = ly == 0 || ly == d - 1
                if (edgeX || edgeY) return if ((edgeY && lx % 2 == 0) || (edgeX && ly % 2 == 0)) (if (hf(x, y, 2205) < 0.30) K_BROKEN else K_COLUMN) else K_OPEN
                if (lx in 2..w - 3 && ly in 2..d - 3 && (lx == 2 || lx == w - 3 || ly == 2 || ly == d - 3)) {   // the cella, with a doorway at each end and gaps where it fell down
                    if ((lx == 2 || lx == w - 3) && ly == d / 2) return K_OPEN
                    return if (hf(x, y, 2206) < 0.16) K_OPEN else K_RUIN
                }
                if (lx == w / 2 && ly == d / 2) return K_STATUE                                              // the statue inside
                return K_OPEN
            }
        }
        val r = hf(x, y, 2210)
        return if (r < 0.0016) K_STATUE else if (r < 0.0023) K_OBELISK else if (r < 0.0060) K_DRUM else if (r < 0.0072) K_BROKEN else K_OPEN
    }

    private fun coastKind(x: Int, y: Int): Int {
        if (abs(y) <= 2 && x >= 440) return K_OPEN                       // the pier deck
        if (abs(y) == 3 && x >= 470 && x % 6 == 0) return K_POST
        if (x >= 900 && x < 904 && abs(y) in 3..6) return K_GUARD         // the lookout at the end of the pier
        val r = hf(x, y, 2300)
        return if (x < shoreX(y)) { if (r < 0.011) K_PALM else if (r < 0.0125) K_HUT else if (r < 0.0132) K_GUARD else K_OPEN }
        else if (r < 0.0012) K_ROCK else K_OPEN
    }

    private fun kindAt(x: Int, y: Int): Int = when (zoneAt(x, y)) { 0 -> cityKind(x, y); 1 -> desertKind(x, y); else -> coastKind(x, y) }
    fun wall(x: Int, y: Int) = kindAt(x, y) != K_OPEN

    // ---------- the walls ----------
    /** Towers rise with the distance from the plaza, so the sky is open where you arrive and the skyline closes in further out. */
    private fun rise(x: Int, y: Int) = 0.22 + 0.78 * ((hypot(x.toDouble(), y.toDouble()) - 18.0) / 110.0).coerceIn(0.0, 1.0)
    private fun tall(x: Int, y: Int, lo: Int, span: Int, seed: Int) = max(3, ((lo + hf(Math.floorDiv(x + 9, P), Math.floorDiv(y + 9, P), seed) * span) * rise(x, y)).toInt())
    override fun height(x: Int, y: Int): Int = when (kindAt(x, y)) {
        K_TOWER_A -> tall(x, y, 8, 16, 2110)
        K_TOWER_B -> tall(x, y, 7, 14, 2111)
        K_SLAB -> tall(x, y, 10, 8, 2112)
        K_SHOP -> 2 + (hf(Math.floorDiv(x + 9, P), Math.floorDiv(y + 9, P), 2113) * 2).toInt()
        K_PALM -> 4; K_PILLAR -> 5; K_COLUMN -> 6; K_BROKEN -> 2; K_RUIN -> 4; K_STATUE -> 3; K_OBELISK -> 11; K_DRUM -> 1
        K_HUT -> 3; K_GUARD -> 6; K_POST -> 2; K_ROCK -> 2; else -> 1 }

    /** Texture family of a wall cell (low 4 bits); a cell that is one of the four TVs adds 16 x (its number + 1). */
    override fun style(x: Int, y: Int): Int {
        val base = when (kindAt(x, y)) { K_TOWER_A -> 0; K_TOWER_B -> 1; K_SLAB, K_PILLAR -> 2; K_SHOP -> 3; K_PALM -> 4; K_COLUMN, K_BROKEN -> 5; K_RUIN -> 6; K_STATUE -> 7
            K_OBELISK -> 8; K_HUT, K_GUARD -> 9; K_POST -> 10; K_ROCK -> 11; else -> 6 }
        val tv = noclipIndex(201, x, y)
        return if (tv >= 0) base + 16 * (tv + 1) else base
    }

    // texture layers
    private const val L_TOWER_A = 0; private const val L_TOWER_B = 1; private const val L_SLAB = 2; private const val L_SHOP = 3; private const val L_TRUNK = 4; private const val L_FRONDS = 5
    private const val L_COLUMN = 6; private const val L_RUIN = 7; private const val L_STATUE = 8; private const val L_OBELISK = 9; private const val L_HUT = 10; private const val L_POST = 11
    private const val L_BAND = 12; private const val L_ROCK = 13; private const val L_TV = 14   // L_TV .. L_TV + 3

    override fun texIndex(style: Int, unit: Int, ht: Int): Int {
        val tv = style shr 4; val s = style and 15
        if (tv > 0) return L_TV + tv - 1                                         // a TV pylon: a stack of TVs
        return when (s) {
            0 -> if (unit == 0) L_BAND else L_TOWER_A
            1 -> if (unit == 0) L_BAND else L_TOWER_B
            2 -> L_SLAB
            3 -> if (unit == 0) L_BAND else L_SHOP
            4 -> if (unit == 0) L_FRONDS else L_TRUNK
            5 -> L_COLUMN; 6 -> L_RUIN; 7 -> L_STATUE; 8 -> L_OBELISK; 9 -> L_HUT; 10 -> L_POST; 11 -> L_ROCK
            else -> L_RUIN }
    }

    // ---------- the ground ----------
    private fun col(r: Double, g: Double, b: Double, n: Double = 1.0) = pack((r * n).toInt(), (g * n).toInt(), (b * n).toInt())
    private fun mix(a: Int, b: Int, t: Double): Int { val u = t.coerceIn(0.0, 1.0)
        return pack((((a shr 16) and 255) * (1 - u) + ((b shr 16) and 255) * u).toInt(), (((a shr 8) and 255) * (1 - u) + ((b shr 8) and 255) * u).toInt(), ((a and 255) * (1 - u) + (b and 255) * u).toInt()) }

    override fun ground(wx: Double, wy: Double, ix: Int, iy: Int, base: Int): Int {
        val n = 0.92 + 0.16 * ((base and 255) / 255.0)
        return when (zoneAt(ix, iy)) { 0 -> cityGround(wx, wy, ix, iy, n); 1 -> desertGround(wx, wy, ix, iy, n); else -> coastGround(wx, wy, ix, iy, n) }
    }

    private fun cityGround(wx: Double, wy: Double, ix: Int, iy: Int, n: Double): Int {
        val lx = Math.floorMod(ix + 9, P); val ly = Math.floorMod(iy + 9, P)
        val fx = wx - ix; val fy = wy - iy
        val grid = fx < 0.07 || fy < 0.07                                                       // the glowing grid
        val street = lx < 4 || ly < 4
        if (street) {
            val centre = (lx == 1 || lx == 2) != (ly == 1 || ly == 2)                           // dashes down the middle of a street
            if (grid) return col(36.0, 210.0, 240.0, n * 0.85)
            if (centre && (if (lx < 4 && ly >= 4) fy else fx) in 0.25..0.75 && ((if (lx < 4 && ly >= 4) iy else ix) % 2 == 0)) return col(255.0, 110.0, 210.0, n)
            val puddle = valueNoiseF(wx * 0.11, wy * 0.11, 2120) > 0.72
            return if (puddle) col(120.0, 70.0, 190.0, n) else col(30.0, 18.0, 62.0, n)
        }
        val bx = Math.floorDiv(ix + 9, P); val by = Math.floorDiv(iy + 9, P)
        val plaza = blockKind(bx, by) == 0 || blockKind(bx, by) == 5
        val check = (ix + iy) % 2 == 0
        if (lx == 4 || lx == 17 || ly == 4 || ly == 17) return if (check) col(255.0, 170.0, 225.0, n) else col(150.0, 235.0, 235.0, n) // sidewalk
        if (plaza) { val ring = hypot(ix - 0.0, iy - 0.0) < 3.0 && bx == 0 && by == 0
            if (grid) return col(255.0, 120.0, 215.0, n)
            return if (ring) col(255.0, 240.0, 120.0, n) else if (check) col(238.0, 228.0, 255.0, n) else col(110.0, 190.0, 230.0, n) }
        return col(52.0, 30.0, 96.0, n)
    }

    private fun desertGround(wx: Double, wy: Double, ix: Int, iy: Int, n: Double): Int {
        if (inTemple(ix, iy, 1)) { val check = ((ix shr 1) + (iy shr 1)) % 2 == 0
            return if (check) col(244.0, 236.0, 250.0, n) else col(186.0, 214.0, 244.0, n) }
        val dune = valueNoiseF(wx * 0.045, wy * 0.045, 2230)
        val rip = 0.5 + 0.5 * sin(wx * 0.9 + 6.0 * valueNoiseF(wx * 0.07, wy * 0.07, 2231) + wy * 0.25)
        val sand = mix(col(176.0, 150.0, 224.0), col(150.0, 236.0, 226.0), dune)                  // lavender to mint: a cool desert
        return mix(sand, col(255.0, 190.0, 226.0), 0.10 * rip).let { c -> col(((c shr 16) and 255).toDouble(), ((c shr 8) and 255).toDouble(), (c and 255).toDouble(), n * (0.92 + 0.12 * rip)) }
    }

    private fun coastGround(wx: Double, wy: Double, ix: Int, iy: Int, n: Double): Int {
        if (abs(iy) <= 2 && ix >= 440) { val plank = ix % 3 == 0; val m = if (plank) 0.82 else 1.0   // pier deck
            return col(214.0, 152.0, 170.0, n * m) }
        val shore = shoreX(iy)
        if (ix < shore - 3) { val k = valueNoiseF(wx * 0.08, wy * 0.08, 2310)                     // beach
            return mix(col(255.0, 196.0, 150.0, n), col(255.0, 150.0, 170.0, n), 0.35 * k + 0.4 * ((ix - 420) / 50.0).coerceIn(0.0, 1.0)) }
        if (ix < shore) return col(255.0, 245.0, 250.0, n * (0.85 + 0.15 * sin(wy * 1.3)))         // foam
        // the sea: teal near the shore, magenta far out, and a glittering path toward the sun
        val far = ((ix - shore) / 220.0).coerceIn(0.0, 1.0)
        val path = exp(-(wy * wy) / 1200.0)
        val wave = 0.5 + 0.5 * sin(wx * 0.55 + 2.0 * valueNoiseF(wx * 0.05, wy * 0.2, 2311) + wy * 0.18)
        var c = mix(col(30.0, 190.0, 205.0), col(150.0, 50.0, 190.0), far)
        c = mix(c, col(255.0, 214.0, 150.0), path * wave * 0.65)
        return col(((c shr 16) and 255).toDouble(), ((c shr 8) and 255).toDouble(), (c and 255).toDouble(), n * (0.88 + 0.2 * wave))
    }

    // ---------- the wall textures ----------
    private fun tex(f: (Int, Int) -> Int) = IntArray(4096) { j -> f(j % 64, j / 64) }
    private fun mirrored(f: (Int, Int) -> Int) = IntArray(4096) { j -> f(63 - j % 64, j / 64) }
    private fun lit(r: Int, g: Int, b: Int) = (pack(r, g, b) and 0xFFFFFF) or (0xFE shl 24)           // alpha 0xFE: a glowing texel

    private val GLYPHS = arrayOf("01110 10001 10011 10101 11001 10001 01110", "00100 01100 00100 00100 00100 00100 01110", "01110 10001 00001 00010 00100 01000 11111",
        "11110 00001 00001 01110 00001 00001 11110", "00010 00110 01010 10010 11111 00010 00010", "11111 10000 11110 00001 00001 10001 01110",
        "00110 01000 10000 11110 10001 10001 01110", "11111 00001 00010 00100 01000 01000 01000", "01110 10001 10001 01110 10001 10001 01110", "01110 10001 10001 01111 00001 00010 01100")

    /** A TV: a grey frame round a screen of glowing static with the level number on it. The wall renderers show every texture mirrored (nothing else on a wall has writing), so it is drawn mirrored here. */
    private fun tvTexture(level: Int): IntArray {
        val s = level.toString(); val gw = 15; val gap = 3; val total = s.length * gw + (s.length - 1) * gap
        val x0 = 32 - total / 2; val y0 = 22
        fun on(x: Int, y: Int): Boolean { val i = (x - x0) / (gw + gap); if (x < x0 || i >= s.length || (x - x0) % (gw + gap) >= gw || y < y0 || y >= y0 + 21) return false
            val gx = ((x - x0) % (gw + gap)) / 3; val gy = (y - y0) / 3; return GLYPHS[s[i] - '0'].split(" ")[gy][gx] == '1' }
        return mirrored { x, y ->
            if (x < 6 || x > 57 || y < 6 || y > 57) { val f = 0.75 + 0.5 * hf(x, y, 2400); pack((78 * f).toInt(), (72 * f).toInt(), (96 * f).toInt()) }
            else if (x < 8 || x > 55 || y < 8 || y > 55) pack(24, 20, 36)
            else if (on(x, y)) lit(235, 255, 255)
            else if (on(x - 1, y - 1)) lit(255, 60, 200)
            else { val v = 50 + 150 * hf(x, y, 2401 + level); val scan = if (y % 3 == 0) 0.55 else 1.0
                lit((v * 0.8 * scan).toInt(), (v * scan).toInt(), (min(255.0, v * 1.25) * scan).toInt()) } }
    }

    override val tex: Array<IntArray> by lazy {
        arrayOf(
            tex { x, y -> val wx = x % 8; val wy = y % 10; val win = wx in 2..5 && wy in 2..7                                       // tower A: navy with lit windows
                if (win) { val r = hf(x / 8, y / 10, 2410); if (r < 0.55) { val c = hf(x / 8, y / 10, 2411); if (c < 0.4) lit(255, 90, 200) else if (c < 0.75) lit(60, 230, 255) else lit(255, 240, 150) } else pack(34, 26, 70) }
                else if (x % 32 < 2) lit(255, 90, 210) else { val f = 0.8 + 0.4 * hf(x, y, 2412); pack((18 * f).toInt(), (12 * f).toInt(), (44 * f).toInt()) } },
            tex { x, y -> val wx = x % 16; val wy = y % 8; val win = wx in 3..12 && wy in 2..5                                       // tower B: violet with wide windows and bands
                if (win) { if (hf(x / 16, y / 8, 2413) < 0.6) lit(120, 255, 220) else pack(60, 34, 110) }
                else if (y % 16 == 0) lit(255, 120, 220) else { val f = 0.8 + 0.4 * hf(x, y, 2414); pack((62 * f).toInt(), (30 * f).toInt(), (118 * f).toInt()) } },
            tex { x, y -> val d = ((x + y) / 9) % 3; val edge = (x + y) % 9 == 0                                                    // billboard slab: neon stripes
                if (edge) pack(10, 6, 24) else if (d == 0) lit(255, 80, 200) else if (d == 1) lit(40, 220, 255) else lit(255, 235, 120) },
            tex { x, y -> if (y < 14) { if ((x / 8) % 2 == 0) pack(255, 170, 215) else pack(250, 250, 255) }                         // shop: striped awning, glowing window, sign
                else if (y in 18..22) lit(255, 80, 210) else if (x in 8..40 && y in 26..56) lit(70, 220, 255) else if (x in 46..56 && y in 30..58) pack(40, 20, 70) else pack(206, 190, 240) },
            tex { x, y -> val f = 0.7 + 0.5 * hf(x / 2, y, 2420) * (if (y % 7 == 0) 0.7 else 1.0); pack((120 * f).toInt(), (84 * f).toInt(), (110 * f).toInt()) },     // palm trunk
            tex { x, y -> val rib = abs(((x + y / 2) % 12) - 6); val f = 0.6 + 0.5 * hf(x, y / 2, 2421)                              // palm fronds
                if (hf(x, y, 2422) < 0.015) pack(255, 150, 190) else pack((20 * f + rib * 2).toInt(), ((150 + rib * 6) * f).toInt().coerceAtMost(255), ((120 + rib * 5) * f).toInt().coerceAtMost(255)) },
            tex { x, y -> val groove = abs((x % 10) - 5); val f = (0.90 + 0.05 * groove) * (0.95 + 0.10 * hf(x, y, 2423)); pack(min(255, (255 * f).toInt()), min(255, (206 * f).toInt()), min(255, (246 * f).toInt())) },   // fluted column
            tex { x, y -> val br = y % 16; val off = if ((y / 16) % 2 == 0) 0 else 14; val mortar = br == 0 || (x + off) % 28 == 0                                  // ruined marble blocks
                if (mortar) pack(150, 140, 186) else { val f = 0.85 + 0.25 * hf(x, y, 2424); val moss = hf(x / 6, y / 6, 2425) > 0.82
                    if (moss) pack((70 * f).toInt(), (190 * f).toInt(), (170 * f).toInt()) else pack(min(255, (246 * f).toInt()), (214 * f).toInt(), min(255, (248 * f).toInt())) } },
            tex { x, y -> val f = 0.9 + 0.2 * hf(x, y, 2426) * (0.5 + 0.5 * (1.0 - abs(x - 32) / 32.0))                               // statue: a marble face
                val head = hypot((x - 32) / 17.0, (y - 26) / 22.0) < 1.0; var c = if (head) pack((248 * f).toInt(), (240 * f).toInt(), (252 * f).toInt()) else pack((190 * f).toInt(), (182 * f).toInt(), (214 * f).toInt())
                if (head && ((x in 24..28 && y in 22..24) || (x in 36..40 && y in 22..24))) c = pack(120, 110, 150)
                if (head && x in 31..33 && y in 25..34) c = pack(214, 204, 230)
                if (head && x in 27..37 && y in 38..39) c = pack(180, 130, 170); c },
            tex { x, y -> val g = x in 28..35 && y % 14 in 3..10                                                                    // obelisk: pink granite with glowing signs
                if (g) lit(60, 230, 255) else { val f = 0.8 + 0.4 * hf(x, y, 2427); pack((236 * f).toInt(), (150 * f).toInt(), (190 * f).toInt()) } },
            tex { x, y -> if ((x / 8) % 2 == 0) pack(255, 160, 205) else pack(255, 248, 242) }.also { t -> for (y in 0 until 64) for (x in 0 until 64) if (y < 6) t[y * 64 + x] = pack(120, 220, 230) },   // beach hut
            tex { x, y -> val f = 0.7 + 0.5 * hf(x / 16, y / 2, 2428) * (if (y % 9 == 0) 0.6 else 1.0); pack((150 * f).toInt(), (104 * f).toInt(), (96 * f).toInt()) },             // pier post
            tex { x, y -> if (y in 28..35) lit(255, 100, 220) else if (y in 24..27 || y in 36..39) lit(60, 230, 255) else pack(14, 8, 34) },                                      // neon band
            tex { x, y -> val f = 0.55 + 0.7 * hf(x / 2, y / 3, 2429); pack((96 * f).toInt(), (80 * f).toInt(), (126 * f).toInt()) },                                           // rock
            tvTexture(noclip0), tvTexture(noclip1), tvTexture(noclip2), tvTexture(noclip3))
    }
    private val noclip0 get() = Level201Aesthetic.noclip[0]; private val noclip1 get() = Level201Aesthetic.noclip[1]
    private val noclip2 get() = Level201Aesthetic.noclip[2]; private val noclip3 get() = Level201Aesthetic.noclip[3]

    // ---------- the sky ----------
    /** 2048 x 256, azimuth around (0 = east, where the sun sets for ever) and elevation 0..90 degrees upward: the striped sun, a pale moon over a neon skyline in the west, twilight clouds between. */
    override val sky: IntArray by lazy {
        val w = skyW; val hh = skyH; val s = IntArray(w * hh)
        fun lerp(a: Int, b: Int, t: Double) = (a + (b - a) * t.coerceIn(0.0, 1.0)).toInt()
        fun ramp(e: Double, stops: Array<IntArray>): IntArray { // stops: [elevation*100, r, g, b]
            for (i in 0 until stops.size - 1) { val a = stops[i]; val b = stops[i + 1]; val e0 = a[0] / 100.0; val e1 = b[0] / 100.0
                if (e <= e1) { val t = ((e - e0) / (e1 - e0)).coerceIn(0.0, 1.0); return intArrayOf(lerp(a[1], b[1], t), lerp(a[2], b[2], t), lerp(a[3], b[3], t)) } }
            val l = stops.last(); return intArrayOf(l[1], l[2], l[3]) }
        val sunset = arrayOf(intArrayOf(0, 255, 176, 70), intArrayOf(10, 255, 96, 150), intArrayOf(32, 190, 70, 200), intArrayOf(70, 70, 36, 150), intArrayOf(100, 28, 16, 96))
        val night = arrayOf(intArrayOf(0, 255, 70, 205), intArrayOf(8, 130, 40, 190), intArrayOf(30, 36, 16, 100), intArrayOf(100, 8, 6, 36))
        val dusk = arrayOf(intArrayOf(0, 255, 206, 236), intArrayOf(14, 210, 170, 255), intArrayOf(45, 130, 100, 230), intArrayOf(100, 62, 44, 156))
        java.util.stream.IntStream.range(0, hh).parallel().forEach { v ->
            val e = v / (hh - 1.0)
            val cs = ramp(e, sunset); val cn = ramp(e, night); val cd = ramp(e, dusk)
            for (u in 0 until w) {
                val a = u * 2 * PI / w
                val we = exp(2.6 * cos(a)); val ww = exp(-2.6 * cos(a)); val wd = exp(2.6 * (abs(sin(a)) - 1.0)) * 1.6
                val tot = we + ww + wd
                var r = (cs[0] * we + cn[0] * ww + cd[0] * wd) / tot; var g = (cs[1] * we + cn[1] * ww + cd[1] * wd) / tot; var b = (cs[2] * we + cn[2] * ww + cd[2] * wd) / tot
                // pastel cloud bands in the twilight, thin and flat
                val cl = valueNoiseF(u / 140.0, v / 11.0, 2500) * 0.6 + valueNoiseF(u / 55.0, v / 5.0, 2501) * 0.4
                if (cl > 0.62 && e in 0.06..0.55) { val k = ((cl - 0.62) / 0.2).coerceIn(0.0, 1.0) * (wd + we * 0.5) / tot; r += (255 - r) * 0.5 * k; g += (170 - g) * 0.45 * k; b += (230 - b) * 0.4 * k }
                // stars where it is night
                if (hf(u, v, 2502) < 0.0035 * ww / tot && e > 0.06) { val sb = 150 + 105 * hf(u, v, 2503); r = max(r, sb); g = max(g, sb); b = max(b, sb) }
                s[v * w + u] = pack(r.toInt(), g.toInt(), b.toInt())
            }
        }
        fun ang(u: Int, u0: Double): Double { var d = abs(u - u0); if (d > w / 2) d = w - d; return d * 360.0 / w }   // degrees of azimuth
        // the sun: a disc half sunk in the sea, striped, hot yellow above and magenta below
        val sunEl = 7.0; val sunR = 12.0
        for (v in 0 until hh) for (u in 0 until w) { val du = ang(u, 0.0) * cos(Math.toRadians(sunEl)); val dv = v * 90.0 / (hh - 1) - sunEl; val d = hypot(du, dv); val o = v * w + u
            if (d < sunR + 0.25) { val rel = (sunR - dv) / (2 * sunR)            // 0 at the top of the disc, 1 at the bottom
                val gap = rel > 0.42 && ((rel * 14.0) % 1.0) < (rel - 0.35) * 0.9
                if (!gap) { val cov = ((sunR + 0.25 - d) / 0.5).coerceIn(0.0, 1.0); val c = s[o]; val sr = 255; val sg = lerp(236, 60, rel); val sb = lerp(110, 170, rel)
                    s[o] = pack(lerp((c shr 16) and 255, sr, cov), lerp((c shr 8) and 255, sg, cov), lerp(c and 255, sb, cov)) } }
            else if (d < sunR * 2.4) { val gl = exp(-(d - sunR) / (sunR * 0.55)) * 0.55; val c = s[o]
                s[o] = pack(min(255, ((c shr 16) and 255) + (255 * gl).toInt()), min(255, ((c shr 8) and 255) + (130 * gl).toInt()), min(255, (c and 255) + (170 * gl).toInt())) } }
        // the moon, west, high, with a pink crescent of shadow
        val moonU = w / 2.0; val moonEl = 30.0; val moonR = 7.5
        for (v in 0 until hh) for (u in 0 until w) { val du = ang(u, moonU) * cos(Math.toRadians(moonEl)); val dv = v * 90.0 / (hh - 1) - moonEl; val d = hypot(du, dv); val o = v * w + u
            if (d < moonR + 0.25) { val sh = hypot(du + 2.6, dv - 1.8) < moonR * 0.92; val cov = ((moonR + 0.25 - d) / 0.5).coerceIn(0.0, 1.0); val c = s[o]; val m = if (sh) pack(255, 244, 255) else pack(214, 150, 236)
                s[o] = pack(lerp((c shr 16) and 255, (m shr 16) and 255, cov), lerp((c shr 8) and 255, (m shr 8) and 255, cov), lerp(c and 255, m and 255, cov)) }
            else if (d < moonR * 2.6) { val gl = exp(-(d - moonR) / (moonR * 0.7)) * 0.5; val c = s[o]
                s[o] = pack(min(255, ((c shr 16) and 255) + (230 * gl).toInt()), min(255, ((c shr 8) and 255) + (170 * gl).toInt()), min(255, (c and 255) + (255 * gl).toInt())) } }
        // the skyline in the west, with lit windows, and a pair of pyramids to the north and south
        for (u in 0 until w) { val dw = ang(u, w / 2.0)
            if (dw < 75) { val ht = (5 + 14 * valueNoiseF(u / 22.0, 0.5, 2510) + 10 * valueNoiseF(u / 6.0, 0.5, 2511) * (1.0 - dw / 75.0)).toInt()
                for (v in 0 until min(ht, hh)) { val win = u % 4 == 1 && v % 3 == 1 && hf(u, v, 2512) < 0.5
                    s[v * w + u] = if (win) (if (hf(u, v, 2513) < 0.5) pack(255, 120, 220) else pack(80, 230, 255)) else pack(20, 10, 52) } } }
        for (c in intArrayOf(w / 4, 3 * w / 4)) for (u in c - 90..c + 90) { val ht = ((90 - abs(u - c)) * 0.45).toInt(); for (v in 0 until min(ht, hh)) {
            val stripe = (v / 3) % 2 == 0; s[v * w + (u + w) % w] = if (stripe) pack(255, 170, 230) else pack(120, 90, 210) } }
        s
    }

    override fun extraSprites(x: Double, y: Double, out: MutableList<DoubleArray>) {}
}
