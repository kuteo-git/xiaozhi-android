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
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * "Ok Google" / "Okay Google" / "Hey Google" wake detector: Vosk's English model restricted to those
 * phrases by a grammar. [GoogleWakeStream] decides, closing the utterance early once the phrase is heard.
 *
 * Vosk is far too slow for the main thread on this CPU, and process() is called there every 60 ms
 * frame, so frames are copied to one worker thread and the detection comes back through [fired].
 */
class VoskWakeWordDetector(context: Context) : WakeWordDetector {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "vosk-wake").apply { isDaemon = true } }

    // Touched only on the worker after it is published.
    @Volatile private var recognizer: Recognizer? = null
    @Volatile private var stream: GoogleWakeStream? = null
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
            val r = Recognizer(m, SAMPLE_RATE, GOOGLE_GRAMMAR).apply { setWords(true) }
            stream = GoogleWakeStream(VoskRecognizer(r), ::currentThreshold)
            recognizer = r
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
        val s = stream ?: return
        if (gen != generation.get()) return
        if (s.accept(frame) && mayFire && gen == generation.get()) fired.set(true)
    }

    override fun reset() {
        generation.incrementAndGet()
        fired.set(false)
        worker.execute { recognizer?.reset(); stream?.reset() }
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
            var wakeAt = -1.0
            Recognizer(m, SAMPLE_RATE, GOOGLE_GRAMMAR).use { r ->
                r.setWords(true)
                val s = GoogleWakeStream(VoskRecognizer(r), ::currentThreshold)
                var i = 0
                while (i < pcm.size && wakeAt < 0) {
                    val n = minOf(1920, pcm.size - i)
                    if (s.accept(pcm.copyOfRange(i, i + n))) wakeAt = (i + n) / 32000.0
                    i += n
                }
            }
            return JSONObject().put("fires", wakeAt >= 0).put("threshold", currentThreshold()).put("wake_at_s", wakeAt)
        }

        private fun currentThreshold(): Double =
            googleThreshold(Settings.googleSensitivity.toDoubleOrNull() ?: AppConfig.GOOGLE_SENSITIVITY.toDouble())

        private const val TAG = "VoskWake"
        private const val SAMPLE_RATE = 16000f
        // ~1 s of 16 kHz PCM16; beyond it the CPU is not keeping up and old audio is worthless.
        private const val MAX_QUEUED_BYTES = 32000
    }
}

private class VoskRecognizer(private val r: Recognizer) : WakeRecognizer {
    override fun accept(frame: ByteArray, size: Int) = r.acceptWaveForm(frame, size)
    override fun result(): String = r.result
    override fun partial(): String = r.partialResult
    override fun finalResult(): String = r.finalResult
}
