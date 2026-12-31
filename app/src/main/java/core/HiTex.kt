package com.backrooms.game
// HiTex.kt - the 512-texel, mip-mapped textures the indoor renderer and the scene shader sample. They are built from the
// 64-texel art of each level (TexSet) on first use, plus any wallpaper images the level names (LevelSpec.wallpapers).
import kotlin.math.*

const val HI_SIZE = 512
const val HI_MIPS = 10          // 512, 256, ... 1
const val HI_CHAIN = 349525     // texels of one texture with all its mips
const val MANILA_TEX = Int.MIN_VALUE   // hiTexOf() key of the Manila Room

/** A square texture with its mip chain: level l is (HI_SIZE shr l) texels wide. */
class MipTex(base: IntArray, cutout: Boolean = false) { // cutout: keeps alpha (a sprite)
    val mip: Array<IntArray>
    init {
        val levels = arrayListOf(base); var s = HI_SIZE
        while (s > 1) {
            val p = levels.last(); val n = s / 2; val w = s
            levels.add(IntArray(n * n) { i ->
                val o = (i / n) * 2 * w + (i % n) * 2
                val a = p[o]; val b = p[o + 1]; val c = p[o + w]; val d = p[o + w + 1]
                if (cutout) { // average colour by how solid each texel is, so clear ones leave no fringe
                    var al = 0; var r = 0; var g = 0; var bl = 0
                    for (t in intArrayOf(a, b, c, d)) { val k = t ushr 24; al += k; r += (t shr 16 and 255) * k; g += (t shr 8 and 255) * k; bl += (t and 255) * k }
                    if (al == 0) 0 else (((al + 2) / 4) shl 24) or (((r + al / 2) / al) shl 16) or (((g + al / 2) / al) shl 8) or ((bl + al / 2) / al)
                } else pack(((a shr 16 and 255) + (b shr 16 and 255) + (c shr 16 and 255) + (d shr 16 and 255) + 2) shr 2,
                    ((a shr 8 and 255) + (b shr 8 and 255) + (c shr 8 and 255) + (d shr 8 and 255) + 2) shr 2,
                    ((a and 255) + (b and 255) + (c and 255) + (d and 255) + 2) shr 2)
            })
            s = n
        }
        mip = levels.toTypedArray()
    }
}

/** [wallAlt] is the level's second wallpaper; it is [wall] itself when there is only one. [arrows]: Level 378's painted walls, by Arrows kind. */
class HiTex(val wall: MipTex, val wallAlt: MipTex, val floor: MipTex, val ceil: MipTex, val panel: MipTex, val arrows: List<MipTex> = emptyList()) {
    val hasAlt get() = wallAlt !== wall
}

/** The 64-texel art blown up: shapes stay fairly crisp (neighbours blend over half a texel) and fine grain breaks up the flat blocks. */
private fun upscale(src: IntArray, grain: Double, seed: Int): IntArray {
    val k = HI_SIZE / 64
    val i0 = IntArray(HI_SIZE); val i1 = IntArray(HI_SIZE); val weight = IntArray(HI_SIZE)
    for (i in 0 until HI_SIZE) {
        val u = (i + 0.5) / k - 0.5; val b = floor(u).toInt()
        i0[i] = Math.floorMod(b, 64); i1[i] = Math.floorMod(b + 1, 64)
        weight[i] = (((u - b - 0.5) * 2 + 0.5).coerceIn(0.0, 1.0) * 256).toInt()
    }
    return IntArray(HI_SIZE * HI_SIZE) { p ->
        val x = p % HI_SIZE; val y = p / HI_SIZE
        val top = Shading.mix(src[i0[y] * 64 + i0[x]], src[i0[y] * 64 + i1[x]], weight[x])
        val bottom = Shading.mix(src[i1[y] * 64 + i0[x]], src[i1[y] * 64 + i1[x]], weight[x])
        val c = Shading.mix(top, bottom, weight[y])
        val f = 1.0 + grain * ((h(x, y, seed) - 0.5) * 1.2 + (h(x shr 2, y shr 2, seed + 1) - 0.5) * 0.8)
        pack(((c shr 16 and 255) * f).roundToInt(), ((c shr 8 and 255) * f).roundToInt(), ((c and 255) * f).roundToInt())
    }
}

/** A wallpaper from assets/textures/ (a HI_SIZE square PNG) above the skirting board of [wall] (its bottom eighth); null if it cannot be read. */
private fun paper(name: String, wall: IntArray): IntArray? {
    val png = runCatching { I18n.reader("textures/$name.png")?.use { BbModel.decodePngRgba(it.readBytes()) } }.getOrNull() ?: return null
    val (width, height, px) = png
    if (width != HI_SIZE || height != HI_SIZE) return null
    val skirting = HI_SIZE * 7 / 8 * HI_SIZE
    return IntArray(HI_SIZE * HI_SIZE) { if (it < skirting) px[it] else wall[it] }
}

private fun buildHi(lv: Int): HiTex {
    val set = if (lv == MANILA_TEX) MANILA else texOf(lv)
    val seed = 9000 + (if (lv == MANILA_TEX) 500 else lv)
    val plain = upscale(set.wall, 0.06, seed)
    val papers = if (lv == MANILA_TEX) emptyList() else levelSpec(lv).wallpapers.mapNotNull { paper(it, plain) }
    val wall = MipTex(papers.getOrElse(0) { plain })
    return HiTex(wall, if (papers.size > 1) MipTex(papers[1]) else wall,
        MipTex(upscale(set.floor, 0.16, seed + 2)), MipTex(upscale(set.ceil, 0.06, seed + 4)), MipTex(upscale(set.panel, 0.02, seed + 6)),
        if (lv == LV_FLOODED) List(Arrows.KINDS) { MipTex(Arrows.paintOn(plain, it)) } else emptyList())
}

/** The Frowner's face (models/texture/frowner.png, clear around the eyes and mouth); empty if it cannot be read. */
val frownerFace: MipTex by lazy {
    val png = runCatching { I18n.reader("models/texture/frowner.png")?.use { BbModel.decodePngRgba(it.readBytes()) } }.getOrNull()
    MipTex(if (png != null && png.first == HI_SIZE && png.second == HI_SIZE) png.third else IntArray(HI_SIZE * HI_SIZE), cutout = true)
}

/** The mip of a sprite texture that suits a sprite [height] pixels tall. */
fun spriteMip(height: Int): Int { var m = 0; while (m < HI_MIPS - 1 && (HI_SIZE shr m) * 2 > height * 3) m++; return m }

/** About 6 MB a level, so only the few used last are kept. */
private val recent = object : LinkedHashMap<Int, HiTex>(8, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, HiTex>?) = size > 4
}

@Synchronized fun hiTexOf(lv: Int): HiTex = recent.getOrPut(lv) { buildHi(lv) }
