package com.backrooms.game
// Settings.kt - menu screens, options, difficulty modes, Explore rules. Shared by desktop and Android (pure Kotlin/JVM, no AWT/Android imports).
import kotlin.math.*

// ---------- Menu screens (shared by both clients), settings, saves ----------
enum class Scr { MAIN, SAVES, MULTI, OPTIONS, PAUSE, GAME, DIFFICULTY, DRESSING }

/** Settings.renderer values: the frame drawn by Canvas, by OpenGL ES, or by Vulkan. */
const val R_CANVAS = 0; const val R_GLES = 1; const val R_VULKAN = 2
val RENDERER_NAMES = listOf("Canvas", "OpenGL ES", "Vulkan")

object Settings {
    const val FOV_MIN = 30; const val FOV_MAX = 110
    @Volatile var fov = 60
    @Volatile var fog = 100  // % of each level's own fog density (0 = no fog)
    @Volatile var renderer = R_CANVAS // how the Android client puts the frame on screen (desktop ignores it)
    /** Height of the frame the game draws (always 16:9, so 1080 = 1920x1080). The screen scales it. Lower is much faster: the cost grows with the pixel count. */
    val FRAME_HEIGHTS = intArrayOf(270, 360, 540, 720, 1080)
    @Volatile var frameH = FRAME_H
    val frameW get() = frameH * 16 / 9
    fun putFrame(h: Int) { frameH = FRAME_HEIGHTS.minByOrNull { abs(it - h) } ?: FRAME_H }

    /** Cap the game loop at this many frames per second. 0 = Ultimate (no limit). Clamped to 20..290 when non-zero. */
    const val FPS_MIN = 20; const val FPS_MAX = 290
    @Volatile var fpsLimit = 0  // 0 = Ultimate
    /** Sticky points on the FPS slider (plus the continuous range). */
    val FPS_PRESETS = listOf(30, 60, 90, 120, 144, 240, 290)
    fun putFpsLimit(v: Int) { fpsLimit = if (v <= 0) 0 else v.coerceIn(FPS_MIN, FPS_MAX) }
    fun fpsLimitName(v: Int = fpsLimit) = if (v <= 0) T("options.ultimate") else "$v"
    /** Slider 0..1: left = 20, near right = 290, far right = Ultimate. */
    fun fpsLimitFrac(v: Int = fpsLimit): Double =
        if (v <= 0) 1.0 else ((v - FPS_MIN).toDouble() / (FPS_MAX - FPS_MIN)).coerceIn(0.0, 0.97)
    fun fpsLimitFromFrac(t: Double): Int {
        if (t >= 0.985) return 0  // Ultimate
        val raw = (FPS_MIN + t.coerceIn(0.0, 1.0) * (FPS_MAX - FPS_MIN)).roundToInt()
        return FPS_PRESETS.firstOrNull { abs(it - raw) <= 4 } ?: raw.coerceIn(FPS_MIN, FPS_MAX)
    }

    /** When true, prefer vsync (FIFO / eglSwapInterval 1). When false, prefer uncapped present (MAILBOX/IMMEDIATE / interval 0). */
    @Volatile var vsync = true
    fun putVsync(on: Boolean) { vsync = on }
    /** Options > Sound: loudness of the soundtrack and of the ambient sound, 0.0 (off) to 1.0. */
    @Volatile var musicVol = 0.8
    @Volatile var ambientVol = 0.8
    fun putMusicVol(v: Double) { musicVol = (Math.round(v.coerceIn(0.0, 1.0) * 10) / 10.0) }
    fun putAmbientVol(v: Double) { ambientVol = (Math.round(v.coerceIn(0.0, 1.0) * 10) / 10.0) }

    /**
     * Render quality (Sodium/Iris-style cost knobs). Affects GPU path and Canvas:
     * 0 = Low (fewer DDA steps, fewer sprites, no film grain / water ripple / glitch rows),
     * 1 = Medium (balanced), 2 = High (full fidelity, default).
     */
    const val Q_LOW = 0; const val Q_MED = 1; const val Q_HIGH = 2
    val QUALITY_NAMES = listOf("options.low", "options.medium", "options.high")
    @Volatile var quality = Q_HIGH
    fun putQuality(q: Int) { quality = q.coerceIn(Q_LOW, Q_HIGH) }
    /** Lamp light on the GPU's voxel meshes (Options > Graphics): 0 = off (a lamp-lit world stays on the raycaster), 1 = on, every point lit by its nearest lamp as the raycaster does,
     *  2 = even, the four lamps round a point blended smoothly (no seams where neighbouring lamps differ). */
    const val LAMPS_OFF = 0; const val LAMPS_ON = 1; const val LAMPS_EVEN = 2
    val LAMP_NAMES = listOf("preset.off", "options.lamp_on", "options.even")
    @Volatile var gpuLamps = LAMPS_EVEN
    fun putGpuLamps(m: Int) { gpuLamps = m.coerceIn(LAMPS_OFF, LAMPS_EVEN) }
    /** Max DDA steps for wall rays. */
    /** Smooth textures, anti-aliased far ground and sun-tinted haze (open worlds with a sun). */
    fun filterOn() = quality >= Q_MED
    /** Indoor levels: smooth lighting, ambient occlusion, lamp-panel glow and smoothed wall edges. */
    fun effectsOn() = quality >= Q_HIGH
    /** Light shafts and floating pollen. */
    fun atmosphereOn() = quality >= Q_HIGH
    fun ddaSteps() = when (quality) { Q_LOW -> 32; Q_MED -> 48; else -> 64 }
    /** Max sprites written into the scene (far ones drop first). */
    fun maxSprites() = when (quality) { Q_LOW -> 24; Q_MED -> 40; else -> Scene.MAX_SPR }
    /** Max glitch/HUD shift rows. */
    fun maxGlitch() = when (quality) { Q_LOW -> 0; Q_MED -> 24; else -> Scene.MAX_GLI }
    fun grainOn() = quality >= Q_HIGH
    fun waterDetail() = quality >= Q_MED

    @Volatile var diff = 1   // index into DIFFS: the difficulty of the game being played. Chosen when a game starts and kept in its save, never in the profile
    val FOG_PRESETS = listOf(0 to "preset.off", 50 to "preset.light", 100 to "preset.default")
    val fogScale get() = fog / 100.0
    fun putFog(f: Int) { fog = f.coerceIn(0, 100) }
    fun fogName(f: Int = fog) = FOG_PRESETS.firstOrNull { it.first == f }?.let { "${T(it.second)} ($f%)" } ?: "${T("menu.custom")} ($f%)"
    fun fogFromFrac(t: Double): Int {
        val f = (t.coerceIn(0.0, 1.0) * 100).roundToInt()
        return FOG_PRESETS.firstOrNull { abs(it.first - f) <= 3 }?.first ?: f
    }
    val explore get() = DIFFS[diff].explore
    val hardcore get() = DIFFS[diff].hardcore
    /** Tag shown next to the FPS counter. */
    fun modeTag() = if (explore) "  ·  " + T("menu.explore") else if (hardcore) "  ·  " + T("menu.hardcore") else ""
    fun putDiff(i: Int) { diff = i.coerceIn(0, DIFFS.size - 1) }
    val PRESETS = listOf(30 to "preset.narrow", 60 to "difficulty.normal", 110 to "preset.quake_pro")
    fun set(f: Int) { fov = f.coerceIn(FOV_MIN, FOV_MAX) }
    fun name(f: Int = fov) = PRESETS.firstOrNull { it.first == f }?.let { "${T(it.second)} ($f)" } ?: "${T("menu.custom")} ($f)"
    fun frac(f: Int = fov) = (f - FOV_MIN).toDouble() / (FOV_MAX - FOV_MIN)
    /** Slider position 0..1 -> FOV; sticks to a preset when within 2 degrees of it. */
    fun fromFrac(t: Double): Int {
        val f = (FOV_MIN + t.coerceIn(0.0, 1.0) * (FOV_MAX - FOV_MIN)).roundToInt()
        return PRESETS.firstOrNull { abs(it.first - f) <= 2 }?.first ?: f
    }
}

/** Difficulty multipliers (Normal = the original game): entity count, entity speed, how far entities notice you,
 *  sprint drain / refill, spawn distance, catch distance, hunger rate, starting rations / almond water. */
class Diff(val name: String, val blurb: String, val count: Double, val speed: Double, val sight: Double, val drain: Double,
           val regen: Double, val spawn: Double, val catchR: Double, val hunger: Double, val kitRations: Int = 2, val kitWater: Int = 1, val explore: Boolean = false, val hardcore: Boolean = false)
/** Explore mode knobs: everything to tune after player feedback is in this one place. */
object ExploreRules {
    /** false = levels you pass through are NOT remembered (they never reach the unlocked-levels drawer). true = remembered like in the other modes. */
    const val SAVE_VISITED_LEVELS = false
    /** Chance (0..1) that a noclip drops you on a Safe & Secure level (LevelDef.safe) instead of the wall's usual destination. */
    const val SAFE_NOCLIP_CHANCE = 0.8
    // Monsters are friendly in Explore: they wander and tag along at a polite distance, never chase or hurt (see Game.update).
}
val DIFFS = listOf(
    Diff("difficulty.easy", "difficulty.fewer_slower_entities_longer_sprint", 0.5, 0.8, 0.8, 0.7, 1.25, 1.4, 0.5, 0.6, 3, 2),
    Diff("difficulty.normal", "difficulty.the_intended_experience", 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 0.6, 1.0, 2, 1),
    Diff("difficulty.hard", "difficulty.more_faster_entities_shorter_sprint", 1.5, 1.15, 1.2, 1.3, 0.85, 0.85, 0.65, 1.25, 1, 1),
    Diff("difficulty.nightmare", "difficulty.a_horde_faster_than_your_sprint", 2.0, 1.3, 1.5, 1.6, 0.7, 0.7, 0.7, 1.6, 1, 0),
    Diff("difficulty.explore", "difficulty.friendly_monsters_safe_levels", 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 0.6, 0.6, 0, 0, explore = true),
    // Nightmare numbers, one life: the difficulty is locked for the whole run and death leads to The Grave (Unnumbered Level), which has no exit
    Diff("difficulty.hardcore", "difficulty.nightmare_one_life_death_leads_to_the", 2.0, 1.3, 1.5, 1.6, 0.7, 0.7, 0.7, 1.6, 1, 0, hardcore = true))
val HARDCORE_IDX = DIFFS.indexOfFirst { it.hardcore }
val NIGHTMARE_IDX = DIFFS.indexOfFirst { it.name == "difficulty.nightmare" }
