package info.dourok.voicebot.control

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A standalone mp3 player, separate from the voice/music pipeline, driven by the /api/mp3 endpoints
 * of [ControlServer]. HA's media_player.r1_direct uses it in place of the flaky DLNA renderer.
 *
 * It deliberately requests NO audio focus, so it plays CONCURRENTLY with the voicebot and the music
 * player (two players may sound at once, by design). Volume is this player's own software volume,
 * independent of the system STREAM_MUSIC volume the control panel's /api/set adjusts.
 *
 * MediaPlayer delivers its prepared/completion/error callbacks on the thread that created it, and
 * only if that thread has a Looper. NanoHTTPD worker threads have none, so every MediaPlayer touch
 * is posted to the main thread; state is published through @Volatile fields the server thread reads.
 */
class Mp3Player(@Suppress("unused") private val context: Context) {

    private val handler = Handler(Looper.getMainLooper())
    private var mp: MediaPlayer? = null          // created/touched only on the main thread

    @Volatile private var state = "stopped"      // playing | paused | buffering | stopped | ended | error
    @Volatile private var url = ""
    @Volatile private var title = ""
    @Volatile private var volume = 1.0f          // 0..1

    /** Replace whatever is playing with [url] and start it as soon as it is prepared. */
    fun play(url: String, title: String) {
        this.url = url
        this.title = title
        handler.post {
            releaseOnMain()
            val m = MediaPlayer()
            try {
                m.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                m.setOnPreparedListener {
                    it.setVolume(volume, volume)
                    it.start()
                    state = "playing"
                }
                m.setOnCompletionListener { state = "ended" }
                m.setOnErrorListener { _, what, extra ->
                    Log.e(TAG, "mp3 error what=$what extra=$extra url=$url")
                    state = "error"
                    releaseOnMain()
                    true
                }
                m.setDataSource(url)
                m.prepareAsync()
                state = "buffering"
                mp = m
            } catch (e: Exception) {
                Log.e(TAG, "mp3 play failed: ${e.message}")
                state = "error"
                try { m.release() } catch (_: Exception) {}
            }
        }
    }

    fun pause() = handler.post {
        mp?.let { try { if (it.isPlaying) { it.pause(); state = "paused" } } catch (_: Exception) {} }
    }

    fun resume() = handler.post {
        mp?.let { try { if (!it.isPlaying) { it.start(); state = "playing" } } catch (_: Exception) {} }
    }

    fun stop() = handler.post { releaseOnMain(); state = "stopped" }

    fun seek(positionSeconds: Int) = handler.post {
        try { mp?.seekTo(positionSeconds * 1000) } catch (_: Exception) {}
    }

    /** level is 0..100; applied as this player's own (independent) software volume. */
    fun setVolume(level: Int) {
        volume = level.coerceIn(0, 100) / 100f
        handler.post { try { mp?.setVolume(volume, volume) } catch (_: Exception) {} }
    }

    fun stateJson(): String {
        var pos = 0
        var dur = 0
        if (state == "playing" || state == "paused") {
            val latch = CountDownLatch(1)
            handler.post {
                try {
                    mp?.let {
                        pos = it.currentPosition / 1000
                        if (it.duration > 0) dur = it.duration / 1000
                    }
                } catch (_: Exception) {
                } finally {
                    latch.countDown()
                }
            }
            try { latch.await(500, TimeUnit.MILLISECONDS) } catch (_: Exception) {}
        }
        return JSONObject()
            .put("state", state)
            .put("position_s", pos)
            .put("duration_s", dur)
            .put("url", url)
            .put("title", title)
            .put("volume", (volume * 100).toInt())
            .toString()
    }

    private fun releaseOnMain() {
        try {
            mp?.reset()
            mp?.release()
        } catch (_: Exception) {
        }
        mp = null
    }

    companion object {
        private const val TAG = "Mp3Player"
    }
}
