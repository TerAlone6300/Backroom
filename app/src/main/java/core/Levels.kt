package com.backrooms.game
// Levels.kt - the level frame: LevelDef and the LevelSpec registry. Shared by desktop and Android (pure Kotlin/JVM, no AWT/Android imports).
import kotlin.math.*

/** eType: 0 none, 1 Hound (chases on sight), 2 Smiler (moves when unseen), 3 Skin-Stealer (looks like a player, closes in),
 *  4 Faceling (a person with no face; in Level 11 it follows you around).
 *  lantern: personal light that follows you. isolated: players cannot see each other on this level. */
class LevelDef(val id: Int, val label: String, val name: String, val blurb: String, val entities: String, val eType: Int, val eCount: Int,
               val period: Int, val ambient: Double, val falloff: Double, val fogK: Double, val tint: IntArray, val accent: Int,
               val lantern: Double = 0.0, val isolated: Boolean = false,
               val calm: Double = 1.0, val cast: IntArray = intArrayOf(),
               val safe: Boolean = false, val lamp0: Double = 1.5, val danger: Int = 1, val unlisted: Boolean = false) { // unlisted: never unlocked, never a destination (the Grave) // danger: Backrooms survival difficulty class (3+ can drag you into Level 139); lamp0: where the lamp lattice starts; safe: rated Safe & Secure (Explore noclips favour these); calm: Level 11 Effect (hostiles notice you less); cast: entity types spawned (empty = eCount x eType)
    val ip = 1.0 / period
}

/** Everything that makes one level. Each level is one object in core/levels (L00_Lobby.kt ... L12_TheCity.kt). */
interface LevelSpec {
    val def: LevelDef
    /** Level ids its 4 not-quite-solid noclip walls lead to. */
    val noclip: IntArray
    /** The ambient sound at a place: the name of a file in assets/audio/ambient (without .ogg). Falls back to level_<id>; silent when neither file exists. */
    fun ambient(x: Double, y: Double): String = soundId(def.id)
    /** Where those walls are, when the level places them itself (one wall cell per entry of [noclip]); null = they are found around the spawn (see NOCLIPS). */
    val noclipCells: List<IntArray>? get() = null
    /** Lamp flicker: thresholds on a per-lamp random number: below [0] (x0.4) the lamp is broken (stutters), below [1] it hums, below [2] it is dead. */
    val flicker: DoubleArray
    /** The maze: true where there is a wall. A pure function of (x, y), so every device sees the same level. */
    fun wall(x: Int, y: Int): Boolean
    /** Paint the 64x64 wall, floor, ceiling and lamp-panel textures. */
    fun textures(t: TexSet)
    /** Images in assets/textures/ (512x512 PNG) that replace the painted wall above its skirting board: the first is the usual one, a second is used in some rooms. */
    val wallpapers: List<String> get() = emptyList()
    /** True where the long-hallway overlay must leave the maze alone. */
    fun keepsMaze(x: Int, y: Int): Boolean = false
    /** Levels with blackout zones set this and answer how lit the lamp cell around (x, y) is: 1 = normal, less = dark. */
    val zones: Boolean get() = false
    /** The floor: 0 dry, 1 still water, 2 dark water with ripples and now and then a larger wave. */
    val water: Int get() = 0
    /** Ceiling lamp panels. A level without them has none drawn; its `flicker` must leave every lamp dead too. */
    val lamps: Boolean get() = true
    /** No music and no ambient sound at all. */
    val silent: Boolean get() = false
    /** Set for levels under an open sky (see OpenWorld). */
    val world: OpenWorld? get() = null
    /** Where you arrive [x, y] (default: near the origin, level 0 near the Manila Room). */
    val spawn: DoubleArray? get() = null
    fun darkness(x: Int, y: Int): Double = 1.0
}

/** Level numbers are the Backrooms Wikidot numbers (the one unnumbered level, The Grave, is -1): the id of a level IS its number (0 1 2 3 4 5 6 11 23 37 75 139 165 182 201 378 414), in this order. */
val LEVEL_SPECS: List<LevelSpec> = listOf(
    Level00Threshold, Level01HabitableZone, Level02AbandonedUtilityHalls, Level03ElectricalStation, Level04AbandonedOffice, Level05TerrorHotel, Level06LightsOut,
    Level11TheCity, Level23PetrifiedGarden, Level37Sublimity, Level75Liminality, Level139WarriorsTrial, Level165LyingBliss, Level182Aromatherapy, Level201Aesthetic, Level378FloodedComplex, Level414HortusAeturnus, LevelUnnumberedGrave)

val LEVELS: List<LevelDef> = LEVEL_SPECS.map { it.def }
private val SPECS_BY_ID: Map<Int, LevelSpec> = LEVEL_SPECS.associateBy { it.def.id }
fun levelExists(id: Int) = id in SPECS_BY_ID
/** The level with this number (Level 0 for an unknown number, e.g. a corrupt save). */
fun levelSpec(id: Int): LevelSpec = SPECS_BY_ID[id] ?: SPECS_BY_ID.getValue(0)
fun levelDef(id: Int): LevelDef = levelSpec(id).def

// Levels the code refers to by number
const val LV_THRESHOLD = 0   // Level 0: yellow halls, the Manila Room, Lobby hallucinations
const val LV_CITY = 11       // Level 11: The City That Never Sleeps
const val LV_SUBLIMITY = 37  // Level 37: pools (water shimmer)
const val LV_FLOODED = 378 // Level 378: the dark flooded complex (arrows on its walls)
const val LV_HORTUS = 414    // Level 414: Hortus Aeturnus, the endless garden (entered through Garden gates, left by a path of flowers)
