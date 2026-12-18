package com.backrooms.game
// AndroidSound.kt - Android: plays the .ogg files of assets/audio with MediaPlayer (Android reads Ogg Vorbis itself).
import android.content.Context
import android.media.MediaPlayer

class AndroidSound(private val ctx: Context) : SoundBackend {
    private val players = arrayOfNulls<MediaPlayer>(4)
    @Volatile private var paused = false

    override fun exists(path: String): Boolean = try { ctx.assets.openFd(path).close(); true } catch (_: Exception) { false }

    @Synchronized override fun play(voice: Int, path: String) {
        stop(voice)
        try {
            val afd = ctx.assets.openFd(path)
            val mp = MediaPlayer()
            mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length); afd.close()
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            mp.setOnPreparedListener { p -> if (!paused) try { p.start() } catch (_: Exception) {} }
            mp.setOnErrorListener { p, _, _ -> try { p.release() } catch (_: Exception) {}; synchronized(this) { if (players[voice] === p) players[voice] = null }; true }
            players[voice] = mp
            mp.prepareAsync()                                  // does not block the game thread
        } catch (_: Exception) {}
    }

    @Synchronized override fun volume(voice: Int, v: Double) { try { players[voice]?.setVolume(v.toFloat(), v.toFloat()) } catch (_: Exception) {} }

    @Synchronized override fun stop(voice: Int) { players[voice]?.let { try { it.release() } catch (_: Exception) {} }; players[voice] = null }

    /** The app left the screen: silence until it is back. */
    @Synchronized fun pause() { paused = true; for (p in players) try { if (p?.isPlaying == true) p.pause() } catch (_: Exception) {} }
    @Synchronized fun resume() { paused = false; for (p in players) try { p?.start() } catch (_: Exception) {} }   // a player that is still preparing starts itself when ready
    @Synchronized fun release() { for (i in 0..3) stop(i) }
}
