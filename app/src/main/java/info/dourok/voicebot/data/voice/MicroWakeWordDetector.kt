package info.dourok.voicebot.data.voice

import android.content.Context
import android.util.Log
import com.aiboxplus.sample_wake_word.MicroWakeWordEngine
import info.dourok.voicebot.data.Settings
import info.dourok.voicebot.domain.voice.WakeWordDetector

/** "OK Nabu" wake detector backed by libmicro_wake_word_jni.so (model embedded in the .so). */
class MicroWakeWordDetector(context: Context) : WakeWordDetector {
    private val engine: MicroWakeWordEngine? = runCatching {
        MicroWakeWordEngine(false).apply {
            if (!initialize()) { Log.e(TAG, "init returned false"); return@runCatching null }
            Log.i(TAG, "microWakeWord (OK Nabu) ready")
        }
    }.onFailure { Log.e(TAG, "init failed: ${it.message}", it) }.getOrNull()

    override val isReady: Boolean get() = engine != null

    // Read on every frame so a panel change applies without a restart; the native call only on change.
    private var cutoff = Float.NaN
    private fun applyCutoff(e: MicroWakeWordEngine) {
        val wanted = Settings.nabuCutoff.toFloatOrNull()?.coerceIn(0f, 1f) ?: return
        if (wanted != cutoff) { e.setProbabilityCutoff(wanted); cutoff = wanted }
    }

    // microWakeWord wants 512-sample chunks; feed the frame in 512-sample slices.
    private val CHUNK = 512
    override fun process(pcm: ByteArray): Boolean {
        val e = engine ?: return false
        applyCutoff(e)
        val total = pcm.size / 2
        val shorts = ShortArray(total)
        for (k in 0 until total) {
            val lo = pcm[k * 2].toInt() and 0xFF
            val hi = pcm[k * 2 + 1].toInt()
            shorts[k] = ((hi shl 8) or lo).toShort()
        }
        var i = 0
        var fired = false
        while (i < total) {
            val n = minOf(CHUNK, total - i)
            if (e.processAudioSamples(shorts.copyOfRange(i, i + n), n)) fired = true
            i += n
        }
        // No AEC on this device (confirmed in logcat), so while our own speaker plays the
        // engine never fires: no cutoff tested keeps the assistant's own voice out. Keep feeding the engine so its internal streaming state stays
        // warm (avoids a cold-start transient when strict drops back to false), but suppress firing.
        return fired && !strict
    }

    override fun reset() { engine?.reset() }

    private var strict = false
    override fun setStrict(strict: Boolean) { this.strict = strict }

    companion object { private const val TAG = "MicroWakeWord" }
}
