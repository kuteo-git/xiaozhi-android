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
