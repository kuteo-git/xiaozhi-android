package info.dourok.voicebot.data.voice

import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import java.util.concurrent.LinkedBlockingQueue

/**
 * The volume knob's knocks, played into one track that stays open for the whole turn.
 *
 * A track of its own per knock was silent on the R1 (2026-12-04, heard by the household and read in
 * the audio HAL's log): every track starting re-applies the output route, and the route reloads the
 * DSP's firmware ("set ctl DSP Firmware PRAM"), which mutes the speaker for ~170 ms -- longer than
 * the 90 ms knock. From standby the output also takes that long to open. So the first knock of a
 * turn is preceded by [PREROLL_MS] of silence, the ones after it join the same running track, and the
 * track is held open with silence for [HOLD_MS] after the last, so a turn reloads the DSP once and
 * inside the silence.
 *
 * Mono PCM16 at one sample rate (the knocks' own); one writer thread, started on the first knock.
 */
class KnockStream(private val sampleRate: Int) {

    private val queue = LinkedBlockingQueue<ShortArray>()
    private val silence = ShortArray(sampleRate * CHUNK_MS / 1000)

    @Volatile private var writer: Thread? = null

    fun play(clip: ShortArray) {
        queue.offer(clip)
        synchronized(this) {
            if (writer?.isAlive != true) writer = Thread(::run, "knock-stream").also { it.start() }
        }
    }

    @Suppress("DEPRECATION")
    private fun run() {
        var track: AudioTrack? = null
        try {
            val minBuf = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            track = AudioTrack(
                AudioManager.STREAM_MUSIC, sampleRate, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, silence.size * 2 * 4), AudioTrack.MODE_STREAM,
            )
            track.setStereoVolume(1f, 1f)
            track.play()
            write(track, ShortArray(sampleRate * PREROLL_MS / 1000))
            var idleMs = 0
            while (idleMs < HOLD_MS) {
                val clip = queue.poll()
                if (clip != null) {
                    write(track, clip)
                    idleMs = 0
                } else {
                    write(track, silence)       // blocks for about CHUNK_MS: the stream paces itself
                    idleMs += CHUNK_MS
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "knock stream failed: ${e.message}")
        } finally {
            try { track?.stop(); track?.release() } catch (_: Exception) {}
            synchronized(this) { writer = null }
            // A knock offered after the loop's last poll but before writer was cleared would wait for
            // the next turn: start again for it.
            if (queue.isNotEmpty()) synchronized(this) {
                if (writer == null) writer = Thread(::run, "knock-stream").also { it.start() }
            }
        }
    }

    private fun write(track: AudioTrack, pcm: ShortArray) {
        var off = 0
        while (off < pcm.size) {
            val n = track.write(pcm, off, pcm.size - off)
            if (n <= 0) throw IllegalStateException("write returned $n")
            off += n
        }
    }

    companion object {
        private const val TAG = "KnockStream"
        const val PREROLL_MS = 300
        const val HOLD_MS = 3_000
        private const val CHUNK_MS = 20
    }
}
