package com.backrooms.game
// Saves.kt - unlocked levels, save games and the profile file. Shared by desktop and Android (pure Kotlin/JVM, no AWT/Android imports).
import java.io.*
import kotlin.math.*

object Progress {
    private val ids: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>().also { it.add(0) } // level numbers discovered (persisted by Store)
    fun has(lv: Int) = lv in ids
    fun all(): List<Int> = ids.sorted()
    fun unlock(lv: Int) { if (levelExists(lv) && !levelDef(lv).unlisted && ids.add(lv)) Store.saveProfile() }
    /** Used by Store when loading the profile: no write back. */
    internal fun load(lv: Int) { if (levelExists(lv)) ids.add(lv) }
    internal fun reset() { ids.clear(); ids.add(0) }
}

/** Before level ids became the Backrooms level numbers, files stored positions in this list (0..12); files without "ids=2" are converted with it. */
private val LEGACY_LEVELS = intArrayOf(0, 1, 2, 3, 4, 5, 37, 6, 75, 139, 182, 201, 11)
private fun legacyId(old: Int) = LEGACY_LEVELS.getOrElse(old) { 0 }

class SaveData(val id: String, val stamp: Long, val level: Int, val x: Double, val y: Double, val a: Double,
               val pitch: Double, val stamina: Double, val playSec: Double,
               val hunger: Double = 1.0, val rations: Int = 0, val water: Int = 0, val lobbyT: Double = 0.0, val diff: Int = 1,
               val seed: Int = LEGACY_SEED) { // saves from before worlds were random have no seed: they were played in the original world
    val hardcore get() = DIFFS.getOrNull(diff)?.hardcore == true
    fun info(): String {
        val m = (playSec / 60).toInt()
        val t = if (m < 1) T("menu.1_min") else if (m < 60) Tf("menu.n_min", m) else "${m / 60}h ${"%02d".format(m % 60)}m"
        return "${java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(stamp))}  ·  ${Tf("menu.s_played", t)}"
    }
}

/** Plain .properties files in a folder each platform provides: profile.properties (FOV + unlocked levels) and saves/<id>.properties. */
object Store {
    private var dir: File? = null
    private fun load(f: File) = java.util.Properties().also { p -> f.inputStream().use { p.load(it) } }
    private fun put(f: File, p: java.util.Properties) {
        val tmp = File(f.path + ".tmp"); tmp.outputStream().use { p.store(it, null) }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    fun init(d: File) {
        I18n.lang = I18n.systemLang()
        dir = d; File(d, "saves").mkdirs()
        runCatching {
            val f = File(d, "profile.properties")
            if (f.exists()) {
                val p = load(f)
                p.getProperty("fov")?.toIntOrNull()?.let { Settings.set(it) }
                p.getProperty("fog")?.toIntOrNull()?.let { Settings.putFog(it) }
                p.getProperty("renderer")?.toIntOrNull()?.let { Settings.renderer = it.coerceIn(R_CANVAS, R_VULKAN) }
                p.getProperty("frame")?.toIntOrNull()?.let { Settings.putFrame(it) }
                p.getProperty("skin")?.let { SkinLibrary.selectedId = it }
                p.getProperty("lang")?.let { I18n.lang = I18n.fromCode(it) }
                p.getProperty("fpsLimit")?.toIntOrNull()?.let { Settings.putFpsLimit(it) }
                p.getProperty("vsync")?.let { Settings.putVsync(it == "1" || it.equals("true", ignoreCase = true)) }
                p.getProperty("musicVol")?.toDoubleOrNull()?.let { Settings.putMusicVol(it) }
                p.getProperty("ambientVol")?.toDoubleOrNull()?.let { Settings.putAmbientVol(it) }
                p.getProperty("quality")?.toIntOrNull()?.let { Settings.putQuality(it) }
                p.getProperty("gpuLamps")?.toIntOrNull()?.let { Settings.putGpuLamps(it) }
                val legacy = p.getProperty("ids") != "2"
                p.getProperty("found")?.split(",")?.forEach { s -> s.trim().toIntOrNull()?.let { Progress.load(if (legacy) legacyId(it) else it) } }
            }
        }
    }

    fun saveProfile() {
        val d = dir ?: return
        runCatching {
            put(File(d, "profile.properties"), java.util.Properties().apply {
                setProperty("fov", Settings.fov.toString()); setProperty("fog", Settings.fog.toString()); setProperty("renderer", Settings.renderer.toString()); setProperty("frame", Settings.frameH.toString()); setProperty("skin", SkinLibrary.selectedId)
                setProperty("lang", I18n.lang)
                setProperty("fpsLimit", Settings.fpsLimit.toString()); setProperty("vsync", if (Settings.vsync) "1" else "0")
                setProperty("musicVol", Settings.musicVol.toString()); setProperty("ambientVol", Settings.ambientVol.toString())
                setProperty("quality", Settings.quality.toString()); setProperty("gpuLamps", Settings.gpuLamps.toString())
                setProperty("ids", "2"); setProperty("found", Progress.all().joinToString(","))
            })
        }
    }

    fun list(): List<SaveData> {
        val d = dir ?: return emptyList()
        return (File(d, "saves").listFiles { f -> f.name.endsWith(".properties") } ?: emptyArray()).mapNotNull { f ->
            runCatching {
                val p = load(f)
                SaveData(f.name.removeSuffix(".properties"), p.getProperty("stamp").toLong(), p.getProperty("level").toInt().let { if (p.getProperty("ids") == "2") it else legacyId(it) },
                    p.getProperty("x").toDouble(), p.getProperty("y").toDouble(), p.getProperty("a").toDouble(),
                    p.getProperty("pitch").toDouble(), p.getProperty("stamina").toDouble(), p.getProperty("playSec").toDouble(),
                    p.getProperty("hunger")?.toDouble() ?: 1.0, p.getProperty("rations")?.toInt() ?: 0, p.getProperty("water")?.toInt() ?: 0, p.getProperty("lobbyT")?.toDouble() ?: 0.0, p.getProperty("diff")?.toIntOrNull() ?: (if (p.getProperty("hardcore") == "1") HARDCORE_IDX else 1), // saves from before difficulty was per game: Normal
                    p.getProperty("seed")?.toIntOrNull() ?: LEGACY_SEED)
            }.getOrNull()
        }.sortedByDescending { it.stamp }
    }

    fun write(s: SaveData) {
        val d = dir ?: return
        runCatching {
            put(File(File(d, "saves"), "${s.id}.properties"), java.util.Properties().apply {
                setProperty("ids", "2"); setProperty("stamp", s.stamp.toString()); setProperty("level", s.level.toString())
                setProperty("x", s.x.toString()); setProperty("y", s.y.toString()); setProperty("a", s.a.toString())
                setProperty("pitch", s.pitch.toString()); setProperty("stamina", s.stamina.toString()); setProperty("playSec", s.playSec.toString())
                setProperty("hunger", s.hunger.toString()); setProperty("rations", s.rations.toString()); setProperty("water", s.water.toString()); setProperty("lobbyT", s.lobbyT.toString()); setProperty("diff", s.diff.toString()); setProperty("hardcore", if (s.hardcore) "1" else "0"); setProperty("seed", s.seed.toString())
            })
        }
    }

    fun delete(id: String) { val d = dir ?: return; File(File(d, "saves"), "$id.properties").delete() }
}
