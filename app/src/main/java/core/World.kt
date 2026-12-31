package com.backrooms.game
// World.kt - maze generators, wall lookup (cached), noclip walls, collision and line of sight. Shared by desktop and Android (pure Kotlin/JVM, no AWT/Android imports).
import kotlin.math.*

// ---------- Worlds: a pure function of (seed, level, x, y); the mazes themselves are in core/levels. Every game has its own random seed, and devices that share a seed see the same maze ----------
private val worldListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
/** For caches built from the world that are not tagged with the seed themselves: called whenever the world changes. */
fun onNewWorld(f: () -> Unit) { worldListeners.add(f) }

/** Starts playing in the world with this seed (a new game, a loaded save, or the multiplayer server's world). */
fun useWorld(seed: Int) {
    if (seed == worldSeed) return
    worldSeed = seed
    worldListeners.forEach { it() }
}

/** Generic room grid: blocks of b cells, walls with probability p, doors dw cells wide. */
fun grid(x: Int, y: Int, b: Int, s: Int, p: Double, dw: Int): Boolean {
    val bx = Math.floorDiv(x, b); val by = Math.floorDiv(y, b)
    val lx = Math.floorMod(x, b); val ly = Math.floorMod(y, b)
    if (lx == 0 && ly == 0) return true
    val span = b - dw - 1
    val gv = 1 + (h(bx, by, s + 1) * span).toInt(); val gh = 1 + (h(bx, by, s + 3) * span).toInt()
    if (lx == 0 && h(bx, by, s) < p && ly !in gv until gv + dw) return true
    if (ly == 0 && h(bx, by, s + 2) < p && lx !in gh until gh + dw) return true
    return false
}

// Deterministic hallway overlays add varied routes without replacing the underlying room maze.
private const val SECT = 96
/** 0 = maze, 1 = corridor wall, 2 = corridor floor. */
private fun corridorCell(
    x: Int, y: Int, horizontal: Boolean,
    start: Int, end: Int, center: Int, width: Int
): Int {
    val along = if (horizontal) x else y
    val across = if (horizontal) y else x
    val half = width / 2
    if (along !in start..end || across < center - half - 1 || across > center + half + 1) return 0
    return if (across == center - half - 1 || across == center + half + 1) 1 else 2
}

private const val LEGACY_SECT = 96

private fun legacyLevel0Hallway(lv: Int, x: Int, y: Int): Int {
    val sx = Math.floorDiv(x, LEGACY_SECT); val sy = Math.floorDiv(y, LEGACY_SECT); val q = lv * 7
    val fixed = levelSpec(lv).world != null // open worlds are the same in every game: their long hallways follow the fixed seed too
    fun r(x0: Int, y0: Int, s0: Int) = if (fixed) hf(x0, y0, s0) else h(x0, y0, s0)
    if (r(sx, sy, 500 + q) > 0.38) return 0
    val horiz = r(sx, sy, 501 + q) < 0.5
    val len = 36 + (r(sx, sy, 502 + q) * 25).toInt()
    val a0 = 6 + (r(sx, sy, 503 + q) * (LEGACY_SECT - len - 12)).toInt() // start along the hallway
    val p0 = 6 + (r(sx, sy, 504 + q) * (LEGACY_SECT - 18)).toInt()       // first side wall across it
    val lx = Math.floorMod(x, LEGACY_SECT); val ly = Math.floorMod(y, LEGACY_SECT)
    val u = if (horiz) lx else ly; val v = if (horiz) ly else lx
    if (v < p0 || v > p0 + 4 || u < a0 - 3 || u >= a0 + len + 3) return 0
    if (v == p0 || v == p0 + 4) return if (u in a0 until a0 + len) 1 else 0
    return 2
}

private fun hallway(lv: Int, x: Int, y: Int): Int {
    return legacyLevel0Hallway(lv, x, y)
}

private fun rawWall(lv: Int, x: Int, y: Int): Boolean {
    val sp = levelSpec(lv)
    if (sp.keepsMaze(x, y)) return sp.wall(x, y)
    return when (hallway(lv, x, y)) { 1 -> true; 2 -> false; else -> sp.wall(x, y) }
}

// The maze is a pure function of (level, x, y) but costs several hashes per cell, so it is cached in 32x32 chunks.
// Chunks are immutable once published, so any thread may read them (renderer workers, game thread, UI thread).
// Each chunk remembers the seed it was built with: the menu keeps drawing a world on another thread while a new game starts, and a chunk of the old world must never be read as the new one.
private class Chunk(val lv: Int, val cx: Int, val cy: Int, val seed: Int, val w: BooleanArray)
private val chunks = java.util.concurrent.atomic.AtomicReferenceArray<Chunk?>(1024)
@Volatile private var chunkMiss = 0

private fun chunk(lv: Int, cx: Int, cy: Int): Chunk {
    val seed = worldSeed
    val i = ((cx * 73856093) xor (cy * 19349663) xor (lv * 83492791)) and 1023
    var free = -1
    for (k in 0..3) { // 4-way probing so two busy chunks never evict each other
        val j = (i + k) and 1023; val c = chunks.get(j)
        if (c == null || c.seed != seed) { if (free < 0) free = j } else if (c.cx == cx && c.cy == cy && c.lv == lv) return c
    }
    val a = BooleanArray(1024); val x0 = cx shl 5; val y0 = cy shl 5
    for (j in 0 until 32) for (k in 0 until 32) a[j * 32 + k] = rawWall(lv, x0 + k, y0 + j)
    if (worldSeed != seed) return chunk(lv, cx, cy) // the world changed while this was being built: start again
    val n = Chunk(lv, cx, cy, seed, a)
    chunks.set(if (free >= 0) free else (i + (chunkMiss++ and 3)) and 1023, n)
    return n
}

fun isWall(lv: Int, x: Int, y: Int): Boolean = chunk(lv, x shr 5, y shr 5).w[((y and 31) shl 5) or (x and 31)]

private class NoclipSet(val seed: Int, val map: Map<Int, List<IntArray>>)
@Volatile private var noclipSet: NoclipSet? = null
/** Each level has 4 not-quite-solid walls (none if LevelSpec.noclip is empty); each leads to a fixed level (LevelSpec.noclip). Where they are depends on the world, so they are found again for every new one. */
val NOCLIPS: Map<Int, List<IntArray>> get() {
    while (true) {
        val seed = worldSeed
        noclipSet?.let { if (it.seed == seed) return it.map }
        val m = computeNoclips()
        if (worldSeed == seed) { noclipSet = NoclipSet(seed, m); return m }
    }
}

private fun computeNoclips(): Map<Int, List<IntArray>> {
    return LEVELS.map { it.id }.associateWith { lv ->
        levelSpec(lv).noclipCells?.let { fixed -> return@associateWith fixed.take(levelSpec(lv).noclip.size) }
        // Level 0: scattered around the Manila Room. Other levels: around the spawn area.
        val ax = if (lv == 0) Manila.CX + 4 else 4; val ay = if (lv == 0) Manila.CY + 4 else 4
        val out = ArrayList<IntArray>()
        val dists = if (lv == 0) doubleArrayOf(58.0, 92.0, 126.0, 160.0, 74.0, 108.0, 142.0, 176.0)
                    else doubleArrayOf(18.0, 35.0, 52.0, 27.0)
        for (k in levelSpec(lv).noclip.indices) {
            val step = if (lv == 0) (2.0 * Math.PI / 8.0) else 2.094
            val ang = lv * 1.3 + k * step + (if (lv != 0 && k == 3) 1.047 else 0.0)
            val dist = dists[k]
            val sx = (ax + cos(ang) * dist).roundToInt(); val sy = (ay + sin(ang) * dist).roundToInt()
            var best: IntArray? = null
            search@ for (r in 0..40) for (dy in -r..r) for (dx in -r..r) {
                if (max(abs(dx), abs(dy)) != r) continue
                val cx = sx + dx; val cy = sy + dy
                if (!isWall(lv, cx, cy) || (lv == 0 && Manila.inClear(cx, cy))) continue
                val exposed = !(isWall(lv, cx + 1, cy) && isWall(lv, cx - 1, cy) && isWall(lv, cx, cy + 1) && isWall(lv, cx, cy - 1))
                if (exposed && out.none { it[0] == cx && it[1] == cy }) { best = intArrayOf(cx, cy); break@search }
            }
            out.add(best ?: intArrayOf(sx, sy))
        }
        out
    }
}

fun noclipIndex(lv: Int, x: Int, y: Int): Int {
    val l = NOCLIPS[lv] ?: return -1
    for (k in l.indices) if (l[k][0] == x && l[k][1] == y) return k
    return -1
}
fun unstable(lv: Int, x: Int, y: Int) = noclipIndex(lv, x, y) >= 0 || lv == LV_FLOODED && Arrows.exitAt(x, y) != null

fun free(lv: Int, nx: Double, ny: Double, r: Double = 0.2) =
    !isWall(lv, floor(nx - r).toInt(), floor(ny - r).toInt()) && !isWall(lv, floor(nx + r).toInt(), floor(ny - r).toInt()) &&
    !isWall(lv, floor(nx - r).toInt(), floor(ny + r).toInt()) && !isWall(lv, floor(nx + r).toInt(), floor(ny + r).toInt())

fun move(lv: Int, x: Double, y: Double, mx: Double, my: Double, sp: Double): Pair<Double, Double> {
    var nx = x; var ny = y
    if (free(lv, x + mx * sp, y)) nx += mx * sp
    if (free(lv, nx, y + my * sp)) ny += my * sp
    return nx to ny
}

fun los(lv: Int, x0: Double, y0: Double, x1: Double, y1: Double): Boolean {
    val n = (hypot(x1 - x0, y1 - y0) / 0.25).toInt() + 1
    for (i in 1 until n) {
        val t = i.toDouble() / n
        if (isWall(lv, floor(x0 + (x1 - x0) * t).toInt(), floor(y0 + (y1 - y0) * t).toInt())) return false
    }
    return true
}
