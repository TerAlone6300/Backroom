// SeedLockTest.kt - Level 414's trees, bushes and ground cover come from the seed alone: the same on every device, Quality setting, thread and order of asking.
// Collisions (the walls) must agree between players, and whatever blocks must be drawn as something even where the GPU's plants are not (Low, Desktop).
//   kotlinc app/src/main/java/core/*.kt app/src/main/java/core/levels/*.kt tools/hortus-test/SeedLockTest.kt -include-runtime -d seedlock-test.jar && java -jar seedlock-test.jar
import com.backrooms.game.*
import java.util.ArrayDeque
import java.util.Random
import kotlin.system.exitProcess

private var failed = 0
private fun verify(ok: Boolean, what: String) { println("  %-96s %s".format(what, if (ok) "PASS" else "FAIL")); if (!ok) failed++ }

private fun cellDigest(x: Int, y: Int): Long {
    val list = ArrayList<MeshPart>(); Hortus.parts(x, y, list)
    var h = if (isWall(414, x, y)) 7L else 3L
    for (p in list) for (d in doubleArrayOf(p.kind.toDouble(), p.x, p.y, p.z, p.h, p.r, p.layer.toDouble(), p.rot, p.n.toDouble(), p.w, p.droop)) h = (h xor java.lang.Double.doubleToLongBits(d)) * 1099511628211L
    val t = Hortus.tree(x, y); if (t != null) h = (h xor (t.layer * 31L + java.lang.Double.doubleToLongBits(t.crownR) + java.lang.Double.doubleToLongBits(t.crownTop))) * 1099511628211L
    return h
}

private fun areaDigest(quality: Int): Long {
    Settings.putQuality(quality); var h = 1469598103934665603L
    for (x in -160..160) for (y in -160..160) h = (h xor cellDigest(x, y)) * 1099511628211L
    return h
}

fun main() {
    println("Quality does not change what grows where")
    val low = areaDigest(Settings.Q_LOW); val med = areaDigest(Settings.Q_MED); val high = areaDigest(Settings.Q_HIGH)
    verify(low == med && med == high, "walls, bushes, trees and ground cover identical at Low, Medium and High")
    var vHigh = 0; var vMed = 0
    for (cx in -4..3) for (cy in -4..3) { vHigh += VoxelMesh.build(Hortus, 414, cx, cy, 0, 0.0, 0.0, true, 1).count; vMed += VoxelMesh.build(Hortus, 414, cx, cy, 0, 0.0, 0.0, true, 0).count }
    verify(vMed < vHigh, "Medium is lighter by facets, not by plants ($vMed against $vHigh vertices)")

    println("Order and threads")
    val cells = ArrayList<Pair<Int, Int>>(); for (x in -170..170) for (y in -170..170) cells.add(x to y)
    val a = HashMap<Pair<Int, Int>, Long>(); val b = HashMap<Pair<Int, Int>, Long>()
    val t1 = Thread { cells.forEach { a[it] = cellDigest(it.first, it.second) } }
    val shuffled = ArrayList(cells); shuffled.shuffle(Random(42))
    val t2 = Thread { shuffled.forEach { b[it] = cellDigest(it.first, it.second) } }
    t1.start(); t1.join(); t2.start(); t2.join()
    verify(cells.all { a[it] == b[it] }, "every cell is the same whatever order and thread it is asked from (${cells.size} cells)")

    println("What blocks is what you see")
    var bushCells = 0; var bushOnFloor = 0; var coverOnWall = 0; var tallCover = 0; var coverCells = 0
    val list = ArrayList<MeshPart>()
    for (x in -300..300) for (y in -300..300) {
        val wall = isWall(414, x, y)
        list.clear(); Hortus.parts(x, y, list)
        if (Hortus.shaped(x, y)) { if (list.isNotEmpty()) { bushCells++; if (!wall) bushOnFloor++ } }
        else if (list.isNotEmpty()) { coverCells++; if (wall) coverOnWall++; for (p in list) if (p.h > 0.9 || (p.kind == PART_MOUND && p.h > 0.5)) tallCover++ }
    }
    verify(bushCells > 5000 && bushOnFloor == 0, "every bush and palm the GPU draws stands on a cell that blocks ($bushCells of them)")
    verify(coverCells > 5000 && coverOnWall == 0, "ground cover grows only where you can walk ($coverCells clumps)")
    verify(tallCover == 0, "ground cover stays below the knee (mounds 0.5, leaves 0.9): nothing that looks solid is walk-through")

    println("Playability")
    val R = 300; val n = 2 * R + 1
    val open = BooleanArray(n * n) { !isWall(414, it % n - R, it / n - R) }
    val seen = BooleanArray(n * n); var best = 0
    for (s in open.indices) if (open[s] && !seen[s]) {
        var size = 0; val q = ArrayDeque<Int>(); q.add(s); seen[s] = true
        while (q.isNotEmpty()) { val c = q.poll(); size++; val x = c % n; val y = c / n
            for ((dx, dy) in arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) { val nx = x + dx; val ny = y + dy; if (nx !in 0 until n || ny !in 0 until n) continue; val i = ny * n + nx; if (open[i] && !seen[i]) { seen[i] = true; q.add(i) } } }
        best = maxOf(best, size)
    }
    val share = 100.0 * best / open.count { it }
    verify(share > 99.0, "the open ground stays one place: ${"%.2f".format(share)}% of it is connected")
    val spawnClear = (-9..9).all { dx -> (-9..9).all { dy -> dx * dx + dy * dy > 64 || !isWall(414, dx, dy) } }
    verify(spawnClear, "the arrival glade is clear inside its ring of bushes")

    println(if (failed == 0) "\nall checks passed" else "\n$failed check(s) FAILED")
    exitProcess(if (failed == 0) 0 else 1)
}
