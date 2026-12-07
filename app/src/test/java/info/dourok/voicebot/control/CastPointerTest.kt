package info.dourok.voicebot.control

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CastPointerTest {
    private fun play(vararg ids: String, start: Int = 0, cast: String? = null) = JSONObject(
        """{"items":[${ids.joinToString(",") { """{"video_id":"$it"}""" }}],"start_index":$start""" +
            (cast?.let { ""","cast":$it""" } ?: "") + "}"
    )

    private val mytube = """{"gateway":"http://10.0.0.2:8180","session_id":"s1"}"""

    @Test
    fun `the song a cast loaded points at that cast`() {
        val p = CastPointer()
        p.played(play("abc", cast = mytube))
        assertEquals("s1", p.forPlaying("abc")?.getString("session_id"))
        assertEquals("http://10.0.0.2:8180", p.forPlaying("abc")?.getString("gateway"))
    }

    @Test
    fun `a song the cast did not load points nowhere`() {
        val p = CastPointer()
        p.played(play("abc", cast = mytube))
        assertNull("a voice request playing over the cast", p.forPlaying("other"))
    }

    @Test
    fun `a play without a cast forgets the last one`() {
        val p = CastPointer()
        p.played(play("abc", cast = mytube))
        p.played(play("abc"))
        assertNull("R1 Control played the same song itself", p.forPlaying("abc"))
    }

    @Test
    fun `the started song is the one pointed at`() {
        val p = CastPointer()
        p.played(play("a", "b", start = 1, cast = mytube))
        assertNull(p.forPlaying("a"))
        assertEquals("s1", p.forPlaying("b")?.getString("session_id"))
    }
}
