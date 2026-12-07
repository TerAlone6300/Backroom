package com.backrooms.game
// OpenWorld.kt - levels under an open sky. Shared by desktop and Android (pure Kotlin/JVM, no AWT/Android imports).
import kotlin.math.*

/** A level with no ceiling: walls of different heights, its own ground colours and a sky panorama. The city, the island and the graveyard are open worlds. */
interface OpenWorld {
    /** Sky panorama of [skyW] x [skyH] (powers of two; 2048 x 256 unless the level says otherwise): azimuth around, elevation 0..90 degrees upward. */
    val sky: IntArray
    val skyW: Int get() = 2048
    val skyH: Int get() = 256
    /** A sun turns on the rich look: smooth textures, haze that takes the colour of the horizon and the sun, light shafts and floating pollen (Options > quality). null = the plain look. */
    val sun: Sun? get() = null
    /** Wall textures (64x64); alpha 0xFE marks glowing texels (lit windows). */
    val tex: Array<IntArray>
    /** Colour far things fade into, and how fast (the city uses 0.0007). */
    val haze: Int
    val hazeK: Double
    /** Colour of the rock overhead where roofed() is true. */
    val roofColor: Int get() = pack(30, 26, 24)
    /** Floors (wall units, 1 = as tall as you are) of the wall cell. */
    fun height(x: Int, y: Int): Int
    /** Worked out once per wall hit: which texture family the wall cell uses. */
    fun style(x: Int, y: Int): Int
    /** Texture for floor row `unit` (0 = the top one) of a wall `ht` floors tall, for the style above. */
    fun texIndex(style: Int, unit: Int, ht: Int): Int
    /** Ground colour at (wx, wy) in cell (ix, iy); `base` is the grain taken from the level's floor texture. */
    fun ground(wx: Double, wy: Double, ix: Int, iy: Int, base: Int): Int
    /** True when the GPU may draw this world from voxel meshes (VoxelMesh) and baked ground (TerrainBake) instead of the CPU raycaster. Needs [bakeFrom], a flat light (no lamps on the ground) and a sun-lit or plain sky.
     *  [dim] (baked into wall vertices and ground colours) and [roofed] (flat rock colour instead of the sky) are covered, and so are lamps when the world says [litByLamps] (Settings.gpuLamps). */
    val gpuMesh: Boolean get() = false
    /** The tree standing in the wall cell (x, y), or null when it is not one: the cell still blocks as a wall, the GPU meshes draw the [TreeShape] instead of the box. */
    fun tree(x: Int, y: Int): TreeShape? = null
    /** Plants the GPU meshes draw in the cell (x, y), a wall or an open one: a plant adds no collision of its own. */
    fun parts(x: Int, y: Int, out: MutableList<MeshPart>) {}
    /** True when the wall cell (x, y) is not drawn as a box but only by its [tree] / [parts] (the walls next to it then show their whole face). */
    fun shaped(x: Int, y: Int): Boolean = tree(x, y) != null
    /** True when lamps light this world (LevelDef period / falloff / ambient, the level's flicker): the mesh shader then lights ground and walls from the lamps round the player. */
    val litByLamps: Boolean get() = false
    /** From this distance (world units) the renderer reads the ground from [TerrainBake] (baked on the CPU) instead of calling [ground] per pixel; null = never. */
    val bakeFrom: Double? get() = null
    /** Changes whenever [ground] changes while the game runs (e.g. a path opens): baked tiles of an older version are rebuilt. */
    val groundVersion: Int get() = 0
    /** Cheaper ground for the extra samples taken on far ground (no sub-pixel detail needed there). */
    fun groundFar(wx: Double, wy: Double, ix: Int, iy: Int, base: Int): Int = ground(wx, wy, ix, iy, base)
    /** Light factor of a floor cell (dark buildings, caves): 1 = normal. */
    fun dim(x: Int, y: Int): Double = 1.0
    /** True where there is rock overhead (tunnels): the sky is hidden. */
    fun roofed(x: Int, y: Int): Boolean = false
    /** Extra sprites around (x, y): [x, y, sprite code]. */
    fun extraSprites(x: Double, y: Double, out: MutableList<DoubleArray>) {}
}

/** [valueNoise] on the fixed world seed (see [hf]). */
fun valueNoiseF(x: Double, y: Double, s: Int, wrap: Int = 1 shl 20): Double {
    val xi = floor(x).toInt(); val yi = floor(y).toInt(); val fx = x - xi; val fy = y - yi
    val x0 = Math.floorMod(xi, wrap); val x1 = Math.floorMod(xi + 1, wrap)
    val a = hf(x0, yi, s); val b = hf(x1, yi, s); val c = hf(x0, yi + 1, s); val d = hf(x1, yi + 1, s)
    val sx = fx * fx * (3 - 2 * fx); val sy = fy * fy * (3 - 2 * fy)
    return a + (b - a) * sx + (c - a) * sy + (a - b - c + d) * sx * sy
}

/** Smooth value noise, tiling every `wrap` cells along x. */
fun valueNoise(x: Double, y: Double, s: Int, wrap: Int = 1 shl 20): Double {
    val xi = floor(x).toInt(); val yi = floor(y).toInt(); val fx = x - xi; val fy = y - yi
    val x0 = Math.floorMod(xi, wrap); val x1 = Math.floorMod(xi + 1, wrap)
    val a = h(x0, yi, s); val b = h(x1, yi, s); val c = h(x0, yi + 1, s); val d = h(x1, yi + 1, s)
    val sx = fx * fx * (3 - 2 * fx); val sy = fy * fy * (3 - 2 * fy)
    return a + (b - a) * sx + (c - a) * sy + (a - b - c + d) * sx * sy
}

/** How the GPU meshes draw a tree: a thin trunk and a rounded (or tiered conical) crown that reaches over the neighbouring cells, instead of the cell's full-height box.
 *  Lengths are world units, z up from the ground; [ox]/[oy] place the trunk inside its cell (0..1), [rot] turns the crown's facets. The raycaster still draws the box. */
class TreeShape(val trunkTop: Double, val crownBase: Double, val crownTop: Double, val crownR: Double, val conical: Boolean, val rot: Double, val ox: Double, val oy: Double, val layer: Int = -1)

const val PART_MOUND = 0; const val PART_FAN = 1; const val PART_PALM = 2

/** A plant for the GPU meshes, standing at world (x, y) on [z]: PART_MOUND a rounded bush [h] high and [r] wide (hydrangeas, bougainvillea, hedges), PART_FAN [n] leaves of length [r] and width ratio [w] spread from one point,
 *  rising [h] and drooping [droop] (1 = the tip comes back to the ground; more = it hangs) (ferns, broad leaves), PART_PALM a trunk [h] high ([layer2] its bark) with a crown of fronds [r] long. [layer] is the atlas layer, [rot] turns it. */
class MeshPart(val kind: Int, val x: Double, val y: Double, val z: Double, val h: Double, val r: Double, val layer: Int, val rot: Double, val n: Int = 7, val w: Double = 0.3, val droop: Double = 0.8, val layer2: Int = 0)
