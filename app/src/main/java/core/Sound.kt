package com.backrooms.game
// Sound.kt - the soundtrack and the ambient sound. Shared by desktop and Android (pure Kotlin/JVM, no AWT/Android imports).
//
// Files are .ogg, bundled in assets/audio (see docs/audio.md):
//   audio/music/menu.ogg                title screen and menus
//   audio/music/level_<id>.ogg          the soundtrack of a level (level_grave for the Grave)
//   audio/ambient/level_<id>.ogg        the ambient sound of a level
//   audio/ambient/level_<id>_<area>.ogg the ambient sound of one area of a level (LevelSpec.ambient); level_<id>.ogg when there is none
// A file that is not there is simply silent. Tracks cross-fade when the level or the area changes.
import kotlin.math.min

/** Plays looping files on numbered voices. The platform provides one (desktop: javax.sound, Android: MediaPlayer). */
interface SoundBackend {
    /** True when the bundled file exists, e.g. "audio/music/menu.ogg". */
    fun exists(path: String): Boolean
    /** Starts [path] on [voice] (0..3), looping from its beginning, silent until [volume] is called. */
    fun play(voice: Int, path: String)
    fun volume(voice: Int, v: Double)
    fun stop(voice: Int)
}

/** The file name part for a level: level_201, level_grave. */
fun soundId(level: Int) = if (level < 0) "level_grave" else "level_$level"

object Sound {
    @Volatile var backend: SoundBackend? = null
    var fadeIn = 2.5      // seconds for a new track to come up
    var fadeOut = 2.0     // seconds for the old one to go

    /** One channel (music or ambient) with two voices, so the old track can fade out while the new one fades in. */
    private class Chan(val v0: Int, val v1: Int) { var cur = -1; var path: String? = null; var vol = 0.0; var old = -1; var oldVol = 0.0 }
    private val music = Chan(0, 1)
    private val ambient = Chan(2, 3)
    private val found = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val sent = DoubleArray(4) { -1.0 }

    private fun pick(b: SoundBackend, vararg paths: String): String? = paths.firstOrNull { p -> found.getOrPut(p) { b.exists(p) } }

    /** Call every frame. [playing]: a game is running (also while it is paused). */
    fun update(dt: Double, scr: Scr, playing: Boolean, level: Int, x: Double, y: Double, dead: Boolean) {
        val b = backend ?: return
        val inGame = playing && (scr == Scr.GAME || scr == Scr.PAUSE)
        val duck = (if (scr == Scr.PAUSE) 0.4 else 1.0) * (if (dead) 0.35 else 1.0)
        val silent = inGame && levelSpec(level).silent
        val m = if (silent) null else if (inGame) pick(b, "audio/music/${soundId(level)}.ogg") else pick(b, "audio/music/menu.ogg")
        val a = if (inGame && !silent) pick(b, "audio/ambient/${levelSpec(level).ambient(x, y)}.ogg", "audio/ambient/${soundId(level)}.ogg") else null
        step(b, music, m, Settings.musicVol * Settings.musicVol * duck, dt)
        step(b, ambient, a, Settings.ambientVol * Settings.ambientVol * duck, dt)
    }

    fun stopAll() { val b = backend ?: return; for (v in 0..3) b.stop(v); for (c in arrayOf(music, ambient)) { c.cur = -1; c.old = -1; c.path = null; c.vol = 0.0 }; sent.fill(-1.0) }

    private fun send(b: SoundBackend, voice: Int, v: Double) { if (kotlin.math.abs(sent[voice] - v) > 0.004 || v == 0.0 && sent[voice] != 0.0) { sent[voice] = v; b.volume(voice, v) } }

    private fun step(b: SoundBackend, c: Chan, target: String?, gain: Double, dt: Double) {
        if (target != c.path) {                                   // another track: the playing one starts to fade out, the new one to fade in
            if (c.old >= 0) { b.stop(c.old); sent[c.old] = -1.0 } // a fade still running is cut: the newest change wins
            if (c.cur >= 0) { c.old = c.cur; c.oldVol = c.vol } else c.old = -1
            c.path = target; c.vol = 0.0
            if (target != null) { c.cur = if (c.old == c.v0) c.v1 else c.v0; sent[c.cur] = -1.0; b.play(c.cur, target) } else c.cur = -1
        }
        if (c.cur >= 0) { c.vol = min(1.0, c.vol + dt / fadeIn); send(b, c.cur, c.vol * gain) }
        if (c.old >= 0) { c.oldVol -= dt / fadeOut; if (c.oldVol <= 0.0) { b.stop(c.old); sent[c.old] = -1.0; c.old = -1 } else send(b, c.old, c.oldVol * gain) }
    }
}
