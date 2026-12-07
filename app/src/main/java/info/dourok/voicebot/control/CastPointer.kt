package info.dourok.voicebot.control

import org.json.JSONObject

/**
 * Which myTube cast the speaker is playing. myTube owns a cast's queue, so a phone that asks the
 * speaker what it plays is pointed at the gateway that holds it (2026-12-07). Only the song that
 * cast loaded is pointed: anything else playing (a voice request, R1 Control's own play) is the
 * speaker's.
 */
class CastPointer {
    @Volatile
    private var loaded: Pair<String, JSONObject>? = null

    /** Called with every /api/media/play body. */
    fun played(play: JSONObject) {
        val cast = play.optJSONObject("cast")
        val items = play.optJSONArray("items")
        val id = items?.optJSONObject(play.optInt("start_index", 0))?.optString("video_id").orEmpty()
        loaded = if (cast != null && id.isNotEmpty()) id to cast else null
    }

    fun forPlaying(videoId: String): JSONObject? = loaded?.takeIf { it.first == videoId }?.second
}
