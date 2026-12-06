package info.dourok.voicebot.data.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleWakeStreamTest {
    private val wake = """{"result":[{"conf":0.5,"word":"okay"},{"conf":1.0,"word":"google"}],"text":"okay google"}"""
    private val talk = """{"result":[{"conf":1.0,"word":"[unk]"}],"text":"[unk]"}"""

    /** One scripted step per frame: a final result, or a partial text. */
    private class Script(private val steps: List<Pair<String?, String>>, private val forced: String) : WakeRecognizer {
        val size get() = steps.size
        var i = -1
        var forcedCalls = 0
        override fun accept(frame: ByteArray, size: Int): Boolean { i++; return steps[i].first != null }
        override fun result(): String = steps[i].first!!
        override fun partial(): String = """{"partial":"${steps[i].second}"}"""
        override fun finalResult(): String { forcedCalls++; return forced }
    }

    private fun run(script: Script): List<Boolean> {
        val stream = GoogleWakeStream(script) { 0.9 }
        return List(script.size) { stream.accept(ByteArray(1920)) }
    }

    @Test fun firesWhenThePartialHoldsThePhraseForThreeFramesWithoutWaitingForSilence() {
        val s = Script(List(3) { null to "okay google" }, forced = wake)
        assertEquals(listOf(false, false, true), run(s))
        assertEquals(1, s.forcedCalls)
    }

    @Test fun aPartialThatFlickersAwayDoesNotForceTheResult() {
        val s = Script(listOf(null to "okay google", null to "okay google", null to "", null to "okay google"), forced = wake)
        assertEquals(listOf(false, false, false, false), run(s))
        assertEquals(0, s.forcedCalls)
    }

    @Test fun theForcedResultStillHasToScore() {
        val s = Script(List(3) { null to "okay google" }, forced = talk)
        assertFalse(run(s).last())
    }

    @Test fun aFinalResultStillFiresOnItsOwn() =
        assertTrue(run(Script(listOf(wake to "okay google"), forced = talk)).single())

    @Test fun thePhraseHasToOpenThePartial() =
        assertEquals(0, Script(List(3) { null to "[unk] okay google" }, forced = wake).also { run(it) }.forcedCalls)
}
