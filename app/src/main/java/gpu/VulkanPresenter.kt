package com.backrooms.game
// VulkanPresenter.kt - Vulkan backend. The work is in C++ (app/src/main/cpp/vk_core.cpp); this is the thin Kotlin side.

import android.view.Surface

class VulkanPresenter private constructor(private var handle: Long, override val name: String) : FramePresenter {
    override fun present(px: IntArray, viewW: Int, viewH: Int): Boolean {
        val h = handle
        return h != 0L && VkNative.present(h, px, viewW, viewH)
    }

    private var texSerial = -1   // a new presenter has empty textures: the first scene frame uploads them

    override fun presentScene(scene: SceneData, viewW: Int, viewH: Int): Boolean {
        val h = handle
        if (h == 0L) return false
        val upload = scene.texSerial != texSerial
        val ok = VkNative.presentScene(h, scene.f, if (upload) scene.tex else null, viewW, viewH)
        if (ok && upload) texSerial = scene.texSerial
        return ok
    }

    // ---- open worlds from voxel meshes (vk_mesh.cpp); mirrors GlesPresenter.presentMesh ----
    private var atlasRef: Array<IntArray>? = null; private var skyRef: IntArray? = null; private var atlasVersion = 0; private var skyVersion = 0
    private val tileRefs = arrayOfNulls<TerrainBake.Tile>(MeshFrame.GPU_TILE_RING * MeshFrame.GPU_TILE_RING)

    override val supportsMesh: Boolean get() { val h = handle; return h != 0L && VkNative.supportsMesh(h) }

    override fun presentMesh(frame: MeshFrame, overlay: IntArray?, viewW: Int, viewH: Int): Boolean {
        val h = handle
        if (h == 0L) return false
        val upAtlas = atlasRef !== frame.atlas
        val upSky = skyRef !== frame.sky
        val newTiles = frame.tiles.filter { tileRefs[MeshFrame.layerOf(it.cx, it.cy)] !== it }
        val layers = IntArray(newTiles.size) { MeshFrame.layerOf(newTiles[it].cx, newTiles[it].cy) }
        val mips = Array(newTiles.size * 4) { newTiles[it / 4].mips[it % 4] }
        val chunks = Array(frame.chunks.size) { frame.chunks[it].verts }
        val counts = IntArray(frame.chunks.size) { frame.chunks[it].count }
        val aVer = if (upAtlas) atlasVersion + 1 else atlasVersion
        val sVer = if (upSky) skyVersion + 1 else skyVersion
        val r = VkNative.presentMesh(
            h, frame.matrix, frame.uniforms, frame.post, aVer, if (upAtlas) frame.atlas else null, sVer, if (upSky) frame.sky else null, frame.skyW, frame.skyH,
            layers, mips, frame.coarse, chunks, counts, frame.tileVerts, frame.tileVertCount, frame.farVerts, overlay, viewW, viewH
        )
        if (r == 1) { // drawn: what was sent is on the GPU now (a skipped frame uploads nothing, so it is sent again)
            if (upAtlas) { atlasVersion = aVer; atlasRef = frame.atlas }
            if (upSky) { skyVersion = sVer; skyRef = frame.sky }
            for (t in newTiles) tileRefs[MeshFrame.layerOf(t.cx, t.cy)] = t
        }
        return r != 0
    }

    override fun release() {
        val h = handle; handle = 0L
        if (h != 0L) VkNative.release(h)
    }

    companion object {
        /** @throws IllegalStateException with the reason when Vulkan cannot be used on this device or surface. */
        fun create(surface: Surface, w: Int, h: Int, preferVsync: Boolean = Settings.vsync): VulkanPresenter {
            val handle = VkNative.create(surface, w, h, preferVsync)
            check(handle != 0L) { VkNative.lastError().ifEmpty { "Vulkan failed to start" } }
            val mode = if (preferVsync) "VSync" else "uncapped"
            return VulkanPresenter(handle, "Vulkan (${VkNative.deviceName(handle)}, $mode)")
        }
    }
}
