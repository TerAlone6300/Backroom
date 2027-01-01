package com.backrooms.game
// L378_FloodedComplex.kt - Level 378: a dark, flooded complex. Shared by desktop and Android (pure Kotlin/JVM, no AWT/Android imports).
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.*

/** Level 378: flooded rooms and corridors like Level 37, but unlit. The way out is painted on the walls (see [Arrows]). */
object Level378FloodedComplex : LevelSpec {
    override val def = LevelDef(378, "level.level_378", "level.flooded_complex", "level.black_water_and_silence", "entity.frowners",
        E_FROWNER, 3, 5, 0.0, 0.14, 0.014, intArrayOf(176, 212, 244), 0x2C6E86, lantern = 1.0, danger = 2)
    override val noclip = intArrayOf() // the exits are at the ends of the arrow trails instead
    // no ambient light (ambient = 0 and every lamp dead, none drawn): all you see by is the light you carry. No sound either.
    override val flicker = doubleArrayOf(0.0, 0.0, 2.0)
    override val lamps = false
    override val silent = true // no music, no ambient sound
    override val water = 2
    override fun wall(x: Int, y: Int): Boolean { // 12-cell blocks: a flooded hall with pillars, or two crossing corridors
        val bx = Math.floorDiv(x, 12); val by = Math.floorDiv(y, 12)
        val lx = Math.floorMod(x, 12); val ly = Math.floorMod(y, 12)
        val hall = h(bx, by, 3781) < 0.45
        // block borders have a doorway that always covers cells 5..6, where the corridors run, so everything connects
        if (lx == 0) return ly !in (if (h(bx, by, 3782) < 0.5) 4..6 else 5..7) && h(bx, by, 3783) < 0.85
        if (ly == 0) return lx !in (if (h(bx, by, 3784) < 0.5) 4..6 else 5..7) && h(bx, by, 3785) < 0.85
        return if (hall) lx % 4 == 0 && ly % 4 == 0 else lx !in 5..6 && ly !in 5..6
    }

    override fun textures(t: TexSet) = t.paint { x, y, i -> // wet dark tile, a high-water mark, black water
        val f = 0.9 + 0.2 * h(x, y, 3786)
        var r = 108.0; var g = 138.0; var b = 146.0
        if (x % 16 == 0 || y % 16 == 0) { r = 70.0; g = 92.0; b = 100.0 }
        if (y >= 46) { r *= 0.55; g *= 0.68; b *= 0.72 }              // below the high-water mark
        if (y == 45 || y == 46) { r = 120.0; g = 150.0; b = 140.0 }  // the line it left
        wall[i] = c(r, g, b, f)
        val grout = x % 16 == 0 || y % 16 == 0
        floor[i] = c(if (grout) 18.0 else 34.0, if (grout) 46.0 else 82.0, if (grout) 62.0 else 108.0, f)
        ceil[i] = c(92.0, 104.0, 112.0, f * (if (x % 32 < 2 || y % 32 < 2) 0.75 else 1.0))
        panel[i] = if (x < 4 || x > 59 || y < 4 || y > 59) pack(92, 108, 118) else pack(176, 216, 232)
    }
}

/**
 * The arrows painted on Level 378's walls. Each 32 x 32 stretch has one trail of one colour; it ends at a wall that is not
 * solid. Worked out from the world seed, so every player of a world sees the same trails.
 */
object Arrows {
    const val SECTOR = 32
    const val BLUE = 0; const val GREEN_FLOWER = 1; const val GREEN = 2; const val PINK = 3; const val RED = 4
    const val KINDS = 5
    private const val REACH = 24   // cells a trail may wander from its start: less than a sector, so neighbours are enough

    /** Where each colour leads. A colour whose level is not in the game yet is not painted. Red leads nowhere you would survive. */
    private val LEADS = intArrayOf(37, 414, 186, 588, -1)
    fun destination(kind: Int) = LEADS[kind]
    private val SHARE = doubleArrayOf(0.34, 0.24, 0.18, 0.05, 0.19)
    private fun painted(kind: Int) = kind == RED || levelExists(LEADS[kind])

    /** [exit] is the wall cell the trail ends at, [stand] the floor cell in front of it; [faces] maps a wall face to its arrow. */
    class Trail(val kind: Int, val path: List<IntArray>, val exit: IntArray, val stand: IntArray, val faces: Map<Long, Int>)

    private data class Key(val seed: Int, val sx: Int, val sy: Int)
    private class Slot(val trail: Trail?)
    private val trails = ConcurrentHashMap<Key, Slot>()

    fun trail(sx: Int, sy: Int): Trail? {
        val key = Key(worldSeed, sx, sy)
        trails[key]?.let { return it.trail }
        if (trails.size > 256) trails.clear()
        return trails.getOrPut(key) { Slot(build(sx, sy)) }.trail
    }

    /** The 3 x 3 trails round a sector, kept so that the lookups of every screen column allocate nothing. */
    private class Near(val seed: Int, val cx: Int, val cy: Int, val trails: Array<Trail?>)
    private val nearby = arrayOfNulls<Near>(16) // shared by the render threads: entries are immutable

    private fun around(cx: Int, cy: Int): Array<Trail?> {
        val slot = (cx and 3) or ((cy and 3) shl 2)
        val n = nearby[slot]
        if (n != null && n.cx == cx && n.cy == cy && n.seed == worldSeed) return n.trails
        val list = arrayOfNulls<Trail>(9)
        for (i in 0..8) list[i] = trail(cx - 1 + i % 3, cy - 1 + i / 3)
        nearby[slot] = Near(worldSeed, cx, cy, list)
        return list
    }

    private fun face(x: Int, y: Int, nx: Int, ny: Int) =
        (x.toLong() shl 34) xor ((y.toLong() and 0xFFFFFFFFL) shl 2) xor (if (nx < 0) 0L else if (nx > 0) 1L else if (ny < 0) 2L else 3L)

    private fun kindOf(sx: Int, sy: Int): Int {
        // near where you arrive: a way home, the garden, and the warning
        val wanted = if (sx == 0 && sy == 0) BLUE else if (sx == -1 && sy == 0) RED else if (sx == 0 && sy == -1) GREEN_FLOWER else {
            var roll = h(sx, sy, 3790); var k = 0
            while (k < KINDS - 1 && roll >= SHARE[k]) { roll -= SHARE[k]; k++ }
            k
        }
        return if (painted(wanted)) wanted else BLUE
    }

    private fun build(sx: Int, sy: Int): Trail? {
        val lv = LV_FLOODED
        val ax = sx * SECTOR + 6 + (h(sx, sy, 3791) * (SECTOR - 12)).toInt()
        val ay = sy * SECTOR + 6 + (h(sx, sy, 3792) * (SECTOR - 12)).toInt()
        var start: IntArray? = null
        search@ for (r in 0..6) for (dy in -r..r) for (dx in -r..r) if (!isWall(lv, ax + dx, ay + dy)) { start = intArrayOf(ax + dx, ay + dy); break@search }
        val s = start ?: return null
        val flood = Garden.Flood(lv, s[0], s[1], REACH)
        // end at the far-off wall the path runs straight into
        var best: List<IntArray>? = null; var far = -1
        for (dy in -REACH..REACH) for (dx in -REACH..REACH) {
            val d = flood.cellDist(s[0] + dx, s[1] + dy)
            if (d < 10 || d > 34 || dx * dx + dy * dy <= far) continue
            val p = flood.pathTo(s[0] + dx, s[1] + dy) ?: continue
            val a = p[p.size - 2]; val b = p.last()
            if (!isWall(lv, 2 * b[0] - a[0], 2 * b[1] - a[1])) continue
            best = p; far = dx * dx + dy * dy
        }
        val path = best ?: return null
        val stand = path.last(); val before = path[path.size - 2]
        val exit = intArrayOf(2 * stand[0] - before[0], 2 * stand[1] - before[1])
        val kind = kindOf(sx, sy)
        val faces = HashMap<Long, Int>()
        var since = 9
        for (i in 0 until path.size - 1) {
            val c = path[i]; val mx = path[i + 1][0] - c[0]; val my = path[i + 1][1] - c[1]
            since++
            if (since < 2) continue
            for (side in intArrayOf(1, -1)) { // the walls beside the path
                val px = -my * side; val py = mx * side
                if (!isWall(lv, c[0] + px, c[1] + py)) continue
                // the wall texture is mirrored on screen, so u grows towards (uy along y, ux along x) below
                val ux = if (py != 0) py else 0; val uy = if (px != 0) -px else 0
                faces[face(c[0] + px, c[1] + py, -px, -py)] = kind * 2 + if (mx * ux + my * uy < 0) 1 else 0
                since = 0
            }
        }
        faces[face(exit[0], exit[1], before[0] - stand[0], before[1] - stand[1])] = kind * 2
        return Trail(kind, path, exit, stand, faces)
    }

    /**
     * The arrow on the face of wall (x, y) that looks towards (nx, ny): kind * 2, plus 1 when it must be drawn mirrored;
     * -1 for none. Where two trails share a face the red one shows: a warning must never be painted over.
     */
    fun at(x: Int, y: Int, nx: Int, ny: Int): Int {
        val cx = Math.floorDiv(x + nx, SECTOR); val cy = Math.floorDiv(y + ny, SECTOR)
        val key = face(x, y, nx, ny)
        var found = -1
        for (trail in around(cx, cy)) {
            val a = trail?.faces?.get(key) ?: continue
            if (a / 2 == RED) return a
            if (found < 0) found = a
        }
        return found
    }

    /** The trail whose way out is the wall cell (x, y), if any. */
    fun exitAt(x: Int, y: Int): Trail? {
        val cx = Math.floorDiv(x, SECTOR); val cy = Math.floorDiv(y, SECTOR)
        var found: Trail? = null
        for (t in around(cx, cy)) {
            if (t == null) continue
            if (t.exit[0] != x || t.exit[1] != y) continue
            if (t.kind == RED) return t
            if (found == null) found = t
        }
        return found
    }

    /** Distance to the nearest end of a red trail. */
    fun redDistance(x: Double, y: Double): Double {
        val cx = Math.floorDiv(floor(x).toInt(), SECTOR); val cy = Math.floorDiv(floor(y).toInt(), SECTOR)
        var best = 1e9
        for (t in around(cx, cy)) {
            if (t == null) continue
            if (t.kind == RED) best = min(best, hypot(t.stand[0] + 0.5 - x, t.stand[1] + 0.5 - y))
        }
        return best
    }

    // ---------- the paint ----------

    private val PAINT = intArrayOf(0x3C8CFF, 0x3CDC6E, 0x3CDC6E, 0xEB5ADC, 0xF02828)

    /** [wall] (HI_SIZE square) with the arrow of [kind] painted at eye height, pointing towards +u. */
    fun paintOn(wall: IntArray, kind: Int): IntArray = IntArray(wall.size) { i ->
        val u = (i % HI_SIZE + 0.5) / HI_SIZE; val v = (i / HI_SIZE + 0.5) / HI_SIZE
        val shaft = u in 0.14..0.60 && abs(v - 0.44) < 0.055
        val head = u in 0.56..0.88 && abs(v - 0.44) < 0.17 * (0.88 - u) / 0.32
        var paint = if (shaft || head) PAINT[kind] else -1
        if (kind == GREEN_FLOWER) { // the mark that says where it leads: a flower under the arrow
            val du = u - 0.38; val dv = v - 0.64
            for (p in 0 until 5) if (hypot(du - 0.06 * cos(p * 1.2566), dv - 0.06 * sin(p * 1.2566)) < 0.042) paint = 0xF4A6D2
            if (hypot(du, dv) < 0.035) paint = 0xFFE24A
        }
        if (paint < 0) wall[i] else {
            val f = 0.86 + 0.28 * h((i % HI_SIZE) / 6, (i / HI_SIZE) / 6, 3793) // uneven brushwork
            pack(((paint shr 16) * f).toInt(), (((paint shr 8) and 255) * f).toInt(), ((paint and 255) * f).toInt())
        }
    }
}
