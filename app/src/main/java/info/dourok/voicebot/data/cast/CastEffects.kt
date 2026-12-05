package info.dourok.voicebot.data.cast

import info.dourok.voicebot.data.bluetooth.R1Shell
import info.dourok.voicebot.data.voice.PlaybackEffects
import info.dourok.voicebot.domain.cast.castPlaybackSession
import info.dourok.voicebot.domain.voice.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/**
 * Gives audio CAST to the R1 (DLNA / AirPlay) the same equalizer and loudness the app puts on its own
 * playback — the thing a listener asked for: "why can't the equalizer turn on when I cast?".
 *
 * The ROM renders a cast through the shared mediaserver process on an AudioTrack the app does not own
 * and leaves untuned, exactly like a phone's music over Bluetooth (see SinkEffects). The session is
 * not available through any API on API 22, so it is found through the R1's shell service and the
 * effects are attached to it from here: an AudioEffect may be created on another process's session.
 *
 * Unlike Bluetooth, there is NO event when a cast starts — the app has no DLNA/AirPlay code — so this
 * polls the mixer on a slow timer, attaches when a cast's track appears and releases when it is gone.
 *
 * Everything that moves or releases effects runs on one thread, so a poll can never race the stop.
 */
class CastEffects(private val shell: R1Shell = R1Shell()) {

    private val scope = CoroutineScope(
        SupervisorJob() + Executors.newSingleThreadExecutor { r ->
            Thread(r, "cast-effects").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    )

    private var loop: Job? = null
    private var effects: PlaybackEffects? = null
    private var attachedSession: Int? = null

    /** The session the effects are attached to, or null when nothing is casting / none was found. */
    fun tunedSession(): Int? = attachedSession

    /** Begin watching for casts. Idempotent. */
    fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            while (isActive) {
                try {
                    poll()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.w("Cast: poll lỗi: ${e.message}")
                }
                delay(POLL_MS)
            }
        }
    }

    /** Stop watching and drop any tuning. */
    fun stop() {
        loop?.cancel()
        loop = null
        scope.launch { detach("đã dừng theo dõi") }
    }

    /** Apply the panel's settings to the attached effects now (called when the EQ panel changes). */
    fun retune() {
        scope.launch { effects?.apply() }
    }

    private suspend fun poll() {
        // A shell that did not answer says nothing about the track, so what is attached stays put;
        // only an answer without an active cast track proves the cast is gone.
        val out = shell.run(DISCOVERY_COMMAND) ?: return
        when (val session = castPlaybackSession(out)) {
            null -> detach("không còn nhạc cast")
            attachedSession -> Unit // same cast still playing — leave the tuning in place
            else -> attach(session)
        }
    }

    private fun attach(session: Int) {
        detach(null)
        val fx = PlaybackEffects(session)
        if (!fx.attached) {
            AppLog.w("Cast: không gắn được EQ/loudness vào session $session")
            return
        }
        effects = fx
        attachedSession = session
        AppLog.i("Cast: đã gắn EQ và loudness vào nhạc cast (session $session)")
    }

    private fun detach(why: String?) {
        val fx = effects ?: return
        fx.release()
        effects = null
        attachedSession = null
        if (why != null) AppLog.i("Cast: gỡ EQ/loudness khỏi nhạc cast ($why)")
    }

    private companion object {
        // API 22 has no push for another process's playback (registerAudioPlaybackCallback is API 26+),
        // so the cast's session is found by polling the mixer. 1s keeps the attach effectively instant
        // to the ear — a cast takes a few seconds to start sounding, and the tuning lands within the
        // next second — without hammering `dumpsys` every frame.
        const val POLL_MS = 1000L

        // ps gives the mediaserver pid; the mixer dump gives the output tracks. Same grep shape as
        // SinkEffects. The marker is split by an empty quote pair so the shell's command echo (which
        // comes back first) does not end the read on its own text.
        const val DISCOVERY_COMMAND =
            "ps | grep mediaserver; " +
                "dumpsys media.audio_flinger | grep -e 'Output thread' -e '^ *[0-9]* *yes' -e '^ *[0-9]* *no'; " +
                "echo __EN''D__"
    }
}
