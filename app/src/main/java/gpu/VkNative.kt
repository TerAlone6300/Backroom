package com.backrooms.game
// VkNative.kt - JNI entry points of libbackrooms_vk.so (app/src/main/cpp/vk_jni.cpp). Android only.

object VkNative {
    init { System.loadLibrary("backrooms_vk") }  // UnsatisfiedLinkError here (no NDK build, odd ABI) is caught by GpuFrameView

    /** Native presenter handle, or 0 when Vulkan cannot be used (then lastError() says why). preferVsync selects FIFO vs MAILBOX/IMMEDIATE. */
    @JvmStatic external fun create(surface: android.view.Surface, w: Int, h: Int, preferVsync: Boolean): Long
    @JvmStatic external fun present(handle: Long, px: IntArray, viewW: Int, viewH: Int): Boolean
    /** data: the scene data (Scene.DATA_W x DATA_H x 4 floats); tex: the texture layers when they changed, else null. */
    @JvmStatic external fun presentScene(handle: Long, data: FloatArray, tex: IntArray?, viewW: Int, viewH: Int): Boolean
    /** True when this device can draw open worlds from voxel meshes (decided when the presenter was created). */
    @JvmStatic external fun supportsMesh(handle: Long): Boolean
    /**
     * An open world from voxel meshes (core MeshFrame). atlas / sky are non-null only when they (re)upload (their versions then change); tileLayers + tileMips
     * (4 mip levels per tile, flattened) are the ground tiles baked since the last frame; chunks + chunkCounts are the wall meshes (7 floats per vertex).
     * Returns 0 = failed, 1 = drawn, 2 = skipped this frame (nothing was uploaded).
     */
    @JvmStatic external fun presentMesh(
        handle: Long, matrix: FloatArray, uniforms: FloatArray, post: FloatArray, atlasVersion: Int, atlas: Array<IntArray>?, skyVersion: Int, sky: IntArray?,
        skyW: Int, skyH: Int, tileLayers: IntArray, tileMips: Array<IntArray>, coarse: IntArray, chunks: Array<FloatArray>, chunkCounts: IntArray,
        tileVerts: FloatArray, tileVertCount: Int, farVerts: FloatArray, overlay: IntArray?, viewW: Int, viewH: Int
    ): Int
    @JvmStatic external fun deviceName(handle: Long): String
    @JvmStatic external fun release(handle: Long)
    @JvmStatic external fun lastError(): String
}
