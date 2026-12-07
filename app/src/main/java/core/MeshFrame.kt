package com.backrooms.game
// MeshFrame.kt - everything the GPU needs to draw one frame of an open world from voxel meshes (see VoxelMesh.kt and Terrain.kt).
// Built by Renderer.buildMesh on the game thread; the presenter uploads what changed (atlas, sky, baked ground tiles, chunk meshes) and draws.

/** Uniform block, as 8 vec4s in this order (see mesh.glsl): see [P] indices. */
class MeshFrame(
    /** View-projection matrix, column-major ([OpenCamera.matrix]). */
    val matrix: FloatArray,
    /** [UNIFORMS] floats: the 68 vec4 uniforms of mesh.glsl (frame, lamp parameters, the lamp window). */
    val uniforms: FloatArray,
    /** Wall meshes of the chunks round the player. */
    val chunks: List<ChunkMesh>,
    /** Ground quads (kind 1: baked tiles, drawn after the far plane) as [VoxelMesh.STRIDE]-float vertices, 6 per quad; [farVerts]: the single far-ground quad (kind 2). */
    val tileVerts: FloatArray, val tileVertCount: Int, val farVerts: FloatArray,
    /** Baked ground tiles with the GPU layer each one lives in (layer = (cx and 7) * 8 + (cy and 7)). */
    val tiles: List<TerrainBake.Tile>,
    /** 64 x 64 colours of the coarse far ground, indexed by (cell and 63) (row = y, column = x). */
    val coarse: IntArray,
    /** Wall texture atlas: every texture is 64 x 64 ARGB; the same array object stays the same while the level does. */
    val atlas: Array<IntArray>,
    /** Sky panorama (skyW x skyH ARGB), same object while the level stays. */
    val sky: IntArray, val skyW: Int, val skyH: Int,
    /** The CPU frame's size: the pixel grid the camera maths of the raycaster is defined on. */
    val viewW: Int, val viewH: Int,
    /** Post effects: fade (0..1), grain amplitude, red pulse (0..255), flash (0..255): as the raycaster applies them. */
    val post: FloatArray,
) {
    companion object {
        const val UNIFORMS = 68 * 4           // mesh.glsl NU, vk_core.h kMeshUniformFloats
        const val LAMP_R = 7; const val LAMP_W = 2 * LAMP_R + 1   // the lamp window: LAMP_W x LAMP_W lamps round the player
        const val LAMPS = 11 * 4              // index of the first lamp brightness in the uniforms
        const val GPU_TILE_RING = 8
        fun layerOf(cx: Int, cy: Int) = (cx and (GPU_TILE_RING - 1)) * GPU_TILE_RING + (cy and (GPU_TILE_RING - 1))
    }
}
