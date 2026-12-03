// MeshDump.kt - writes a Hortus Aeturnus frame as voxel meshes (what the GPU gets) plus the CPU raycaster frame next to it, for tools/scene-test/gles-mesh-test.cpp.
//   kotlinc app/src/main/java/core/*.kt app/src/main/java/core/levels/*.kt tools/scene-test/MeshDump.kt -include-runtime -d meshdump.jar
//   java -cp meshdump.jar MeshDumpKt /tmp/mesh.dump 0.3 [level [x y [lampMode [camH [pitch [fov [empty]]]]]]   (writes /tmp/mesh.dump and /tmp/mesh.dump.cpu.png; default level 414 near (40, 40))
//   tools/scene-test/run-mesh.sh /tmp/mesh.dump /tmp/mesh.ppm  (draws it with mesh.glsl on Mesa GLES; compare with the .cpu.png)
import com.backrooms.game.*
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO
import java.awt.image.BufferedImage

fun main(args: Array<String>) {
    val out = args[0]; val ang = args[1].toDouble(); val lv = args.getOrNull(2)?.toInt() ?: 414
    Settings.putQuality(Settings.Q_HIGH)
    args.getOrNull(5)?.toIntOrNull()?.let { Settings.putGpuLamps(it) } // lamp light of the lamp-lit worlds: 0 off, 1 on, 2 even (default)
    val r = Renderer(); val W = r.W; val H = r.H
    val g = Game(); g.enter(lv)
    if (args.size >= 5) { g.x = args[3].toDouble(); g.y = args[4].toDouble() }
    else { var bx = 40; var by = 40; while (isWall(lv, bx, by) || isWall(lv, bx + 2, by)) bx++; g.x = bx + 0.5; g.y = by + 0.5 }
    g.pitch = args.getOrNull(7)?.toDouble() ?: 0.0; g.a = ang
    args.getOrNull(6)?.toDouble()?.let { g.camH = it }          // camera height in floors (default: the player's eye)
    args.getOrNull(8)?.toIntOrNull()?.let { Settings.fov = it } // field of view in degrees
    val px = IntArray(W * H)
    val others = if (args.getOrNull(9) == "empty") emptyList() else listOf(doubleArrayOf(g.x + 3.0 * Math.cos(ang + 0.15), g.y + 3.0 * Math.sin(ang + 0.15), 0.0, 5.0, 3.0), doubleArrayOf(g.x + 5.0 * Math.cos(ang - 0.2), g.y + 5.0 * Math.sin(ang - 0.2), 0.0, 6.0, 1.0))
    repeat(4) { r.render(px, g, 5.0, others, false); r.buildMesh(g, 5.0) }; Thread.sleep(3000)
    repeat(2) { r.render(px, g, 5.0, others, false); r.buildMesh(g, 5.0) }
    val img = BufferedImage(W, H, BufferedImage.TYPE_INT_RGB); img.setRGB(0, 0, W, H, px, 0, W); ImageIO.write(img, "png", File("$out.cpu.png"))
    val f = r.buildMesh(g, 5.0)!!
    val buf = ByteArrayOutputStream(); val d = DataOutputStream(buf)
    fun i32(v: Int) { d.writeByte(v); d.writeByte(v shr 8); d.writeByte(v shr 16); d.writeByte(v shr 24) }
    fun f32(v: Float) = i32(java.lang.Float.floatToRawIntBits(v))
    i32(0x4853454D); i32(W); i32(H)
    f.matrix.forEach { f32(it) }; f.uniforms.forEach { f32(it) }
    i32(f.atlas.size); f.atlas.forEach { a -> for (i in 0 until 4096) i32(a[i]) }
    i32(f.skyW); i32(f.skyH); for (i in 0 until f.skyW * f.skyH) i32(f.sky[i])
    f.coarse.forEach { i32(it) }
    i32(f.tiles.size); for (t in f.tiles) { i32(t.cx); i32(t.cy); for (m in t.mips) m.forEach { i32(it) } }
    i32(f.tileVertCount); for (i in 0 until f.tileVertCount * VoxelMesh.STRIDE) f32(f.tileVerts[i])
    f.farVerts.forEach { f32(it) }
    val wc = f.chunks.sumOf { it.count }; i32(wc); for (c in f.chunks) for (i in 0 until c.count * VoxelMesh.STRIDE) f32(c.verts[i])
    f.post.forEach { f32(it) }
    val ov = IntArray(W * H); r.renderOverlay(ov, g, 5.0, others, false); ov.forEach { i32(it) }
    File(out).writeBytes(buf.toByteArray())
    println("dump ok: chunks=${f.chunks.size} wallVerts=$wc tiles=${f.tiles.size} tileVerts=${f.tileVertCount} atlas=${f.atlas.size}")
    System.exit(0)
}
