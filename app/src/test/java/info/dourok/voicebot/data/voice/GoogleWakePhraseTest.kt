package info.dourok.voicebot.data.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleWakePhraseTest {
    private fun result(vararg words: Pair<String, Double>) =
        """{"result":[${words.joinToString(",") { """{"conf":${it.second},"end":1.0,"start":0.5,"word":"${it.first}"}""" }}],"text":"x"}"""

    @Test fun okayWithHalfConfidenceFiresBecauseFirstWordIsDoubled() =
        assertTrue(googleWakeFires(result("okay" to 0.5, "google" to 1.0), 0.9))

    @Test fun trailingWordsDoNotMatter() =
        assertTrue(googleWakeFires(result("hey" to 1.0, "google" to 1.0, "[unk]" to 0.8), 0.9))

    @Test fun phraseNotAtStartDoesNotFire() =
        assertFalse(googleWakeFires(result("[unk]" to 1.0, "hey" to 1.0, "google" to 1.0), 0.5))

    @Test fun weakGoogleFiresOnlyAtLowerThreshold() {
        val r = result("okay" to 0.42, "google" to 0.79)
        assertFalse(googleWakeFires(r, 0.9))
        assertTrue(googleWakeFires(r, 0.75))
    }

    @Test fun googleAloneDoesNotFire() = assertFalse(googleWakeFires(result("google" to 1.0), 0.5))

    @Test fun heyIsNotDoubled() = assertFalse(googleWakeFires(result("hey" to 0.5, "google" to 1.0), 0.9))

    @Test fun unknownLeadDoesNotFire() = assertFalse(googleWakeFires(result("[unk]" to 1.0, "google" to 1.0), 0.5))

    @Test fun emptyResultDoesNotFire() = assertFalse(googleWakeFires("""{"text":""}""", 0.5))

    @Test fun sensitivityMapsToThreshold() {
        assertEquals(0.9, googleThreshold(0.2), 1e-9)
        assertEquals(0.5, googleThreshold(1.0), 1e-9)
        assertEquals(1.0, googleThreshold(0.0), 1e-9)
    }
}
