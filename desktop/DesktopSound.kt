package com.backrooms.game
// DesktopSound.kt - desktop: plays the .ogg files of assets/audio through javax.sound. Java cannot read Ogg Vorbis by itself; the Vorbis decoder
// (VorbisSPI + JOrbis) is bundled into the jar by the build, see docs/audio.md. Without it, or without a sound card, the game simply stays silent.
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.UnsupportedAudioFileException

/** Where the decoded sound goes. The real one is a sound card line; a test can count the bytes instead. */
interface PcmSink { fun write(b: ByteArray, n: Int); fun close() }

class DesktopSound(private val openSink: (AudioFormat) -> PcmSink? = ::lineSink) : SoundBackend {
    private class Voice { @Volatile var gain = 0.0; @Volatile var stop = false }
    private val voices = arrayOfNulls<Voice>(4)
    @Volatile var broken: String? = null; private set

    override fun exists(path: String): Boolean = openStream(path)?.also { it.close() } != null

    @Synchronized override fun play(voice: Int, path: String) {
        stop(voice)
        if (broken != null) return
        val v = Voice(); voices[voice] = v
        Thread({ pump(v, path) }, "sound-$voice").apply { isDaemon = true; start() }
    }
    @Synchronized override fun volume(voice: Int, v: Double) { voices[voice]?.gain = v }
    @Synchronized override fun stop(voice: Int) { voices[voice]?.stop = true; voices[voice] = null }

    private fun fail(why: String) { if (broken == null) { broken = why; System.err.println("sound: $why") } }

    /** Decodes the file again and again and feeds it to the sink, scaled by the voice's volume, until the voice is stopped. */
    private fun pump(v: Voice, path: String) {
        var sink: PcmSink? = null
        try {
            val buf = ByteArray(8192)
            while (!v.stop) {
                val raw = openStream(path) ?: return
                raw.use {
                    val ogg = AudioSystem.getAudioInputStream(BufferedInputStream(it))
                    val base = ogg.format
                    val pcm = AudioFormat(AudioFormat.Encoding.PCM_SIGNED, base.sampleRate, 16, base.channels, base.channels * 2, base.sampleRate, false)
                    val dec = AudioSystem.getAudioInputStream(pcm, ogg)
                    if (sink == null) sink = openSink(pcm) ?: run { fail("no audio output device"); return }
                    var n = dec.read(buf)
                    while (!v.stop && n != -1) { if (n > 0) { scale(buf, n, v.gain); sink!!.write(buf, n) }; n = dec.read(buf) }
                }
            }
        } catch (e: UnsupportedAudioFileException) { fail("cannot read $path: the Ogg Vorbis decoder is missing from the classpath (docs/audio.md)")
        } catch (e: Throwable) { fail("$path: $e")
        } finally { sink?.close() }
    }

    companion object {
        /** 16-bit little-endian samples times the gain. */
        fun scale(b: ByteArray, n: Int, gain: Double) {
            if (gain >= 0.999) return
            var i = 0
            if (gain <= 0.0005) { while (i < n) { b[i] = 0; i++ }; return }
            while (i + 1 < n) {
                val s = ((b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xFF)) * gain
                val r = s.toInt().coerceIn(-32768, 32767)
                b[i] = r.toByte(); b[i + 1] = (r shr 8).toByte(); i += 2
            }
        }

        /** A bundled file: in the jar, or in the repo when run from source. */
        fun openStream(path: String): InputStream? {
            val cl = DesktopSound::class.java.classLoader
            return cl?.getResourceAsStream(path) ?: cl?.getResourceAsStream("assets/$path")
                ?: listOf("app/src/main/assets/$path", "../app/src/main/assets/$path").map { File(it) }.firstOrNull { it.isFile }?.inputStream()
        }
    }
}

private fun lineSink(fmt: AudioFormat): PcmSink? = try {
    val line = AudioSystem.getSourceDataLine(fmt)
    line.open(fmt, (fmt.sampleRate * fmt.frameSize * 0.25).toInt() / fmt.frameSize * fmt.frameSize) // a quarter of a second: volume changes are heard quickly
    line.start()
    object : PcmSink { override fun write(b: ByteArray, n: Int) { line.write(b, 0, n) }; override fun close() { line.stop(); line.close() } }
} catch (e: Throwable) { null }
