// BottleFloorTest.kt - the Almond Water bottle (BbModelRenderer) must stand on the same floor the raycaster draws, at every distance and head angle.
// Its lowest pixel is compared with the row the raycaster gives the floor at the nearest corner of the base: horizon + H * vs * eye / depth.
// Build and run from the repo root:
//   kotlinc $(find app/src/main/java/core -name "*.kt") tools/bottle-test/BottleFloorTest.kt -include-runtime -d bottle-test.jar && java -jar bottle-test.jar
import com.backrooms.game.*
import java.io.File
import kotlin.math.abs
import kotlin.math.tan
import kotlin.system.exitProcess

fun main() {
    val model = BbModel.load(File("app/src/main/assets/models/items/Almond_Water_Bottle.bbmodel").inputStream()) { File("app/src/main/assets/models/texture/$it").inputStream() } ?: run { println("cannot load the model (run from the repo root)"); exitProcess(2) }
    println("model: ${model.tris.size} triangles, lowest point at ${model.minY}")
    var worst = 0.0; var checked = 0
    for (fov in doubleArrayOf(60.0, 90.0)) for (hzOffset in intArrayOf(0, 60, -60, 130)) for (distance in doubleArrayOf(1.2, 1.6, 2.5, 4.0, 7.0, 12.0)) {
        val w = 640; val h = 480; val pl = tan(Math.toRadians(fov / 2)); val vs = 0.66 / pl
        val hz = h / 2 + hzOffset; val eye = 0.5
        val px = IntArray(w * h); val wall = DoubleArray(w) { 1e9 }
        BbModelRenderer.draw(px, w, h, wall, model, distance, 0.0, 0.0, 0.0, 0.0, 0.0, pl, 0.30, { 1.0 }, hz.toDouble(), eye, h * vs)
        val feet = (h - 1 downTo 0).firstOrNull { y -> (0 until w).any { px[y * w + it] != 0 } } ?: continue
        val floorRow = hz + h * vs * eye / (distance - 0.30 / model.height * 4.0 * 1.2)
        if (floorRow > h - 3 || floorRow < 0) continue          // the floor there is off the screen: nothing to compare
        val error = abs(feet - floorRow); worst = maxOf(worst, error); checked++
    }
    println("compared $checked placements (2 fields of view x 4 horizons x 6 distances, those whose floor is on the screen): worst error ${"%.1f".format(worst)} px")
    val ok = checked > 20 && worst <= 4.0
    println(if (ok) "PASS: the bottle stands on the floor" else "FAIL: the bottle floats or sinks")
    exitProcess(if (ok) 0 else 1)
}
