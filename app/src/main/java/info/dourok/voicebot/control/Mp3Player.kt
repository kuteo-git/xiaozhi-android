package info.dourok.voicebot.control

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import info.dourok.voicebot.data.voice.PlaybackEffects
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A standalone mp3 player, separate from the voice/music pipeline, driven by the /api/mp3 endpoints
 * of [ControlServer]. HA's media_player.r1_direct uses it in place of the flaky DLNA renderer.
 *
 * It requests NO audio focus, so it plays CONCURRENTLY with the voicebot and the music player (two
 * players may sound at once, by design). Volume is this player's own software volume, independent of
 * the system STREAM_MUSIC volume the control panel's /api/set adjusts.
 *
 * WHY IT DOWNLOADS FIRST. This device's old `mediaserver` wedges whenever MediaPlayer's HTTP source
 * path is stressed: an interrupted prepareAsync, or a source served while still being written (the TTS
 * flow regenerates a file and plays it, racing the write), leaves a half-open HTTP client behind and
 * then every later prepare — app restart included — hangs forever in "buffering", recoverable only by
 * reboot. So the player never hands an http(s) URL to MediaPlayer: it downloads the whole file to the
 * app cache on a worker thread, fsyncs it, then plays the LOCAL file. A file source never touches the
 * fragile HTTP client, so a bad or truncated download fails cleanly (onError) instead of wedging.
 *
 * MediaPlayer delivers its callbacks on the Looper of the creating thread, so the player lives on a
 * dedicated HandlerThread (the voicebot keeps the MAIN Looper busy with UNI_4MIC, which starved
 * onPrepared). A generation counter, bumped on every play()/stop(), lets a superseded download abort
 * and its result be discarded. State is published through @Volatile fields the NanoHTTPD thread reads.
 */
class Mp3Player(private val context: Context) {

    private val thread = HandlerThread("Mp3Player").apply { start() }
    private val handler = Handler(thread.looper)
    private val downloadExec = Executors.newSingleThreadExecutor()

    // The R1 is a headless, mains-powered speaker, so its Wi-Fi sits in power-save: the radio sleeps
    // between beacons and ICMP still answers, but a sustained TCP transfer to HA stalls and times out
    // (SocketTimeout on download and stream alike). A held high-perf Wi-Fi lock disables power-save so
    // the link stays up for fetches. Never released — the speaker is always powered.
    private val wifiLock = try {
        (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Mp3Player")
            .apply { setReferenceCounted(false); acquire() }
    } catch (e: Exception) {
        Log.e(TAG, "wifi lock failed: ${e.message}"); null
    }

    private var mp: MediaPlayer? = null           // created/touched only on the HandlerThread
    // The panel's EQ and loudness on this player's own session. Found by asking the player, not the
    // mixer: this ROM lists a MediaPlayer's track under the app's pid, so CastEffects (which looks for
    // mediaserver's pid) never saw it. Lives and dies with [mp].
    private var effects: PlaybackEffects? = null
    private var currentFile: File? = null         // the downloaded file now loaded; deleted on release
    @Volatile private var gen = 0                  // bumped per play()/stop(); invalidates older downloads

    @Volatile private var state = "stopped"       // playing | paused | buffering | stopped | ended | error
    @Volatile private var url = ""
    @Volatile private var title = ""
    @Volatile private var volume = 1.0f           // 0..1
    @Volatile private var lastError = ""          // diagnostics: surfaced in stateJson

    /** Replace whatever is playing with [url]: a small clip is downloaded then played locally, a big
     *  file is streamed (see the branch in the worker below). */
    fun play(url: String, title: String) {
        this.url = url
        this.title = title
        handler.post {
            val g = ++gen
            releaseNow()
            lastError = ""                              // this attempt starts clean
            state = "buffering"
            downloadExec.submit {
                // Hybrid by size. A SMALL clip (TTS) is downloaded and played from a local file: the
                // TTS flow regenerates it and races MediaPlayer's HTTP prepare, which wedges this ROM,
                // and a tiny download is cheap. A BIG file (music) is STREAMED straight from the URL:
                // downloading whole multi-MB files back to back exhausts this speaker's weak Wi-Fi until
                // every connection times out, while progressive streaming stays light. Unknown size
                // (HEAD failed) streams too.
                val size = contentLength(url)
                if (g != gen) return@submit
                if (size in 0..SMALL_MAX) {
                    var f: File? = null
                    for (attempt in 1..3) {                       // a transient Wi-Fi drop costs a retry
                        if (g != gen) break
                        f = try { downloadToCache(url, g) } catch (e: Exception) {
                            lastError = "dl:${e.javaClass.simpleName}:${e.message}"
                            Log.e(TAG, "mp3 download attempt $attempt failed: ${e.message}"); null
                        }
                        if (f != null) break
                        try { Thread.sleep(500) } catch (_: Exception) {}
                    }
                    handler.post {
                        if (g != gen) { f?.delete(); return@post }
                        if (f == null) { state = "error"; return@post }
                        start(f.absolutePath, f)
                    }
                } else {
                    handler.post {
                        if (g != gen) return@post
                        start(url, null)                          // stream the big file over HTTP
                    }
                }
            }
            // Watchdog: download + prepare of a LAN file is a few seconds at most. If this request is
            // still "buffering" long after, a download stalled or the ROM's mediaserver hiccuped; give
            // up cleanly so a queue driver (pytube) reads idle and advances instead of waiting forever.
            handler.postDelayed({
                if (g == gen && state == "buffering") {
                    Log.e(TAG, "mp3 buffering timeout, giving up url=$url")
                    releaseNow()
                    state = "error"
                }
            }, BUFFER_TIMEOUT_MS)
        }
    }

    /** Download [url] fully to the app cache, aborting if a newer request bumped [gen]. */
    private fun downloadToCache(url: String, g: Int): File? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 15000
            instanceFollowRedirects = true
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) { lastError = "http $code"; Log.e(TAG, "mp3 download http $code url=$url"); return null }
            val f = File(context.cacheDir, "mp3play_$g.dat")
            conn.inputStream.use { input ->
                FileOutputStream(f).use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        if (g != gen) { f.delete(); return null }   // aborted
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                    out.fd.sync()                                   // flush to disk before MediaPlayer reads it
                }
            }
            return f
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Play an already-local file that the caller wrote (the control server streams an HTTP POST body
     * straight to disk, so HA PUSHES the clip to the speaker instead of the speaker fetching it from
     * HA — this ROM's outbound link to HA stalls, but the inbound path to :8088 is reliable). Takes
     * ownership of [f] and deletes it on release.
     */
    fun playFile(f: File, title: String) {
        this.url = "push:" + f.name
        this.title = title
        handler.post {
            val g = ++gen
            releaseNow()
            lastError = ""                              // this attempt starts clean
            state = "buffering"
            start(f.absolutePath, f)
            handler.postDelayed({
                if (g == gen && state == "buffering") {
                    Log.e(TAG, "mp3 push prepare timeout")
                    releaseNow()
                    state = "error"
                }
            }, BUFFER_TIMEOUT_MS)
        }
    }

    /** HEAD [url] for its byte size; -1 if unknown (then the caller streams rather than downloads). */
    private fun contentLength(url: String): Long {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            connectTimeout = 4000
            readTimeout = 4000
            instanceFollowRedirects = true
        }
        return try {
            if (conn.responseCode in 200..299) conn.contentLength.toLong() else -1L
        } catch (e: Exception) {
            lastError = "head:${e.javaClass.simpleName}:${e.message}"
            -1L
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Start playback from [dataSource] (a local file path for a downloaded clip, or an http URL to
     * stream). [file], when non-null, is the downloaded file to delete on release. Listeners are set
     * per MediaPlayer (never reused across instances).
     */
    private fun start(dataSource: String, file: File?) {
        currentFile = file
        try {
            val m = MediaPlayer()
            m.setOnPreparedListener {
                effects = PlaybackEffects(it.audioSessionId)
                it.setVolume(volume, volume)
                it.start()
                state = "playing"
            }
            m.setOnCompletionListener { state = "ended" }
            m.setOnErrorListener { _, what, extra ->
                lastError = "mp $what/$extra"
                Log.e(TAG, "mp3 error what=$what extra=$extra url=${this.url}")
                state = "error"
                handler.post { releaseNow() }
                true
            }
            m.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            m.setDataSource(dataSource)
            m.prepareAsync()
            mp = m
        } catch (e: Exception) {
            lastError = "start:${e.javaClass.simpleName}:${e.message}"
            Log.e(TAG, "mp3 start failed: ${e.message}")
            state = "error"
            releaseNow()
        }
    }

    // Transport controls act only once the song is prepared. start()/pause()/seek() while the player
    // is Preparing ("buffering") throw and half-start the session. The state guard keeps them to the
    // Started/Paused states.
    fun pause() = handler.post {
        if (state == "playing") { try { mp?.pause(); state = "paused" } catch (_: Exception) {} }
    }

    fun resume() = handler.post {
        if (state == "paused") { try { mp?.start(); state = "playing" } catch (_: Exception) {} }
    }

    fun stop() = handler.post {
        ++gen                                       // invalidate any in-flight download
        releaseNow()
        state = "stopped"
    }

    fun seek(positionSeconds: Int) = handler.post {
        if (state == "playing" || state == "paused") {
            try { mp?.seekTo(positionSeconds * 1000) } catch (_: Exception) {}
        }
    }

    /** level is 0..100; applied as this player's own (independent) software volume. */
    fun setVolume(level: Int) {
        volume = level.coerceIn(0, 100) / 100f
        handler.post { try { mp?.setVolume(volume, volume) } catch (_: Exception) {} }
    }

    /** Apply the panel's EQ and loudness to what is playing now. */
    fun retune() = handler.post { effects?.apply() }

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
            .put("error", lastError)
            .toString()
    }

    /** Release the player and delete the downloaded file. Runs on the HandlerThread only. */
    private fun releaseNow() {
        effects?.release()
        effects = null
        try { mp?.release() } catch (_: Exception) {}
        mp = null
        currentFile?.let { try { it.delete() } catch (_: Exception) {} }
        currentFile = null
    }

    companion object {
        private const val TAG = "Mp3Player"
        private const val BUFFER_TIMEOUT_MS = 12_000L
        private const val SMALL_MAX = 3_000_000L   // ≤3MB (a TTS clip) downloads; bigger streams
    }
}
