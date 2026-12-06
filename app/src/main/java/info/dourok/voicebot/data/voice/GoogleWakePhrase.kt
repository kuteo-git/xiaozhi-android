package info.dourok.voicebot.data.voice

import org.json.JSONObject

/** Grammar handed to Vosk: only these phrases (and "[unk]" for everything else) can be recognized. */
const val GOOGLE_GRAMMAR = """["ok google","okay google","hey google","[unk]"]"""

/** Sensitivity 0..1 (higher = easier) to the score a phrase must reach: 0 -> 1.0, 1 -> 0.5. */
fun googleThreshold(sensitivity: Double): Double = 1.0 - 0.5 * sensitivity.coerceIn(0.0, 1.0)

/**
 * Whether a Vosk final result (setWords(true) JSON) starts with "ok/okay/hey google" and scores at
 * least [threshold]. The phrase must open the result: the same words inside running speech are what
 * false-wake on talk. The score is the weaker of the two words; "ok" and "okay" are two grammar
 * entries that split the posterior, so a clear "Okay Google" reads ~0.5 on its first word and that
 * is doubled. "hey" has no sibling and is taken as is.
 */
fun googleWakeFires(resultJson: String, threshold: Double): Boolean {
    val words = JSONObject(resultJson).optJSONArray("result") ?: return false
    if (words.length() < 2) return false
    val first = words.getJSONObject(0)
    val second = words.getJSONObject(1)
    if (second.optString("word") != "google") return false
    val firstConf = first.optDouble("conf", 0.0)
    val firstScore = when (first.optString("word")) {
        "ok", "okay" -> minOf(1.0, 2 * firstConf)
        "hey" -> firstConf
        else -> return false
    }
    return minOf(firstScore, second.optDouble("conf", 0.0)) >= threshold
}

/** The part of a Vosk recognizer the wake rule reads, so the rule can run on a script in tests. */
interface WakeRecognizer {
    fun accept(frame: ByteArray, size: Int): Boolean
    fun result(): String
    fun partial(): String
    fun finalResult(): String
}

/**
 * The wake rule over a stream of frames. A final result is judged as it comes. Vosk only closes an
 * utterance after ~0.8 s of silence, and not at all while the user goes straight on into the request,
 * so once the partial has opened with the phrase for [EARLY_FINAL_FRAMES] frames running the
 * utterance is closed there and judged. Measured on the Mac (tools/google_wake_eval): the wake comes
 * ~0.8 s sooner, detection is unchanged, false wakes go from ~0.8 to ~1.4-1.8 an hour of talk.
 */
class GoogleWakeStream(private val r: WakeRecognizer, private val threshold: () -> Double) {
    private var streak = 0

    fun accept(frame: ByteArray): Boolean {
        val json = if (r.accept(frame, frame.size)) {
            r.result()
        } else {
            streak = if (opensWithWakePhrase(JSONObject(r.partial()).optString("partial"))) streak + 1 else 0
            if (streak < EARLY_FINAL_FRAMES) return false
            r.finalResult()
        }
        streak = 0
        return googleWakeFires(json, threshold())
    }

    fun reset() { streak = 0 }

    companion object {
        const val EARLY_FINAL_FRAMES = 3
    }
}

internal fun opensWithWakePhrase(partial: String): Boolean {
    val words = partial.trim().split(' ')
    return words.size >= 2 && words[0] in setOf("ok", "okay", "hey") && words[1] == "google"
}
