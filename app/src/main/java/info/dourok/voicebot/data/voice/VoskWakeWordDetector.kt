package info.dourok.voicebot.data.voice

import android.content.Context
import android.util.Log
import info.dourok.voicebot.data.AppConfig
import info.dourok.voicebot.data.Settings
import info.dourok.voicebot.domain.voice.AppLog
import info.dourok.voicebot.domain.voice.WakeWordDetector
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * "Ok Google" / "Okay Google" / "Hey Google" wake detector: Vosk's English model restricted to those
 * phrases by a grammar. Detection happens only on a final result, i.e. after Vosk hears the phrase end.
 *
 * Vosk is far too slow for the main thread on this CPU, and process() is called there every 60 ms
 * frame, so frames are copied to one worker thread and the detection comes back through [fired].
 */
class VoskWakeWordDetector(context: Context) : WakeWordDetector {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "vosk-wake").apply { isDaemon = true } }

    // Touched only on the worker after it is published.
    @Volatile private var recognizer: Recognizer? = null
    private var model: Model? = null

    private val fired = AtomicBoolean(false)
    private val queuedBytes = AtomicInteger(0)
    // reset() bumps it so frames queued before the reset cannot fire after it.
    private val generation = AtomicInteger(0)
    @Volatile private var strict = false

    init {
        VoskModelStore.ensure(context) { dir -> if (dir != null) worker.execute { load(dir.absolutePath) } }
    }

    private fun load(path: String) {
        try {
            LibVosk.setLogLevel(LogLevel.WARNINGS)
            val m = Model(path)
            model = m
            loadedModel = m
            recognizer = Recognizer(m, SAMPLE_RATE, GOOGLE_GRAMMAR).apply { setWords(true) }
            Log.i(TAG, "vosk ready")
            AppLog.i("Vosk (Ok Google) sẵn sàng")
        } catch (e: Throwable) {
            Log.e(TAG, "load failed: ${e.message}", e)
            AppLog.e("Vosk không nạp được model: $e cause=${e.cause} @ ${e.stackTrace.take(3).joinToString(" < ")}")
            AppLog.e("Vosk model files: " + java.io.File(path).walk().filter { it.isFile }.joinToString { "${it.relativeTo(java.io.File(path))}=${it.length()}" })
        }
    }

    override val isReady: Boolean get() = recognizer != null

    override fun process(pcm: ByteArray): Boolean {
        if (recognizer != null && queuedBytes.get() <= MAX_QUEUED_BYTES) {
            val frame = pcm.copyOf()
            val gen = generation.get()
            // No AEC on this device, so our own TTS would wake it; keep feeding but never fire while strict.
            val mayFire = !strict
            queuedBytes.addAndGet(frame.size)
            worker.execute { feed(frame, gen, mayFire) }
        }
        return fired.getAndSet(false)
    }

    private fun feed(frame: ByteArray, gen: Int, mayFire: Boolean) {
        queuedBytes.addAndGet(-frame.size)
        val r = recognizer ?: return
        if (gen != generation.get()) return
        if (!r.acceptWaveForm(frame, frame.size)) return
        val json = r.result
        val sensitivity = Settings.googleSensitivity.toDoubleOrNull() ?: AppConfig.GOOGLE_SENSITIVITY.toDouble()
        if (mayFire && googleWakeFires(json, googleThreshold(sensitivity)) && gen == generation.get()) fired.set(true)
    }

    override fun reset() {
        generation.incrementAndGet()
        fired.set(false)
        worker.execute { recognizer?.reset() }
    }

    override fun setStrict(strict: Boolean) { this.strict = strict }

    companion object {
        @Volatile private var loadedModel: Model? = null

        /**
         * Runs 16 kHz mono PCM16 through the loaded model and the wake rule on a fresh recognizer, so
         * detection can be checked on the device without making a sound. Null until the model is loaded.
         */
        fun selfTest(pcm: ByteArray): JSONObject? {
            val m = loadedModel ?: return null
            val threshold = googleThreshold(Settings.googleSensitivity.toDoubleOrNull() ?: AppConfig.GOOGLE_SENSITIVITY.toDouble())
            val results = JSONArray()
            var fires = false
            Recognizer(m, SAMPLE_RATE, GOOGLE_GRAMMAR).use { r ->
                r.setWords(true)
                fun take(json: String) {
                    val o = JSONObject(json)
                    if ((o.optJSONArray("result")?.length() ?: 0) == 0) return
                    results.put(o)
                    if (googleWakeFires(json, threshold)) fires = true
                }
                var i = 0
                while (i < pcm.size) {
                    val n = minOf(1920, pcm.size - i)
                    if (r.acceptWaveForm(pcm.copyOfRange(i, i + n), n)) take(r.result)
                    i += n
                }
                take(r.finalResult)
            }
            return JSONObject().put("fires", fires).put("threshold", threshold).put("results", results)
        }

        private const val TAG = "VoskWake"
        private const val SAMPLE_RATE = 16000f
        // ~1 s of 16 kHz PCM16; beyond it the CPU is not keeping up and old audio is worthless.
        private const val MAX_QUEUED_BYTES = 32000
    }
}
