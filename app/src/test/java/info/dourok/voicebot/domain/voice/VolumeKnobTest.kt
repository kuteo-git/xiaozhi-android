package info.dourok.voicebot.domain.voice

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The household's Zigbee knob (Moes SYT-ZB01, Home Assistant automation `button.r1`) turns the R1's
 * volume one hardware step per detent. The R1 has 15 steps on STREAM_MUSIC.
 */
class VolumeKnobTest {

    private val max = 15

    @Test
    fun `a detent up is one step up`() = assertEquals(8, VolumeKnob.target(current = 7, delta = 1, max = max))

    @Test
    fun `a fast turn moves as many steps as detents`() =
        assertEquals(13, VolumeKnob.target(current = 7, delta = 6, max = max))

    @Test
    fun `up stops at the top`() = assertEquals(15, VolumeKnob.target(current = 13, delta = 9, max = max))

    @Test
    fun `down stops at one step, never at silence`() =
        assertEquals(1, VolumeKnob.target(current = 3, delta = -9, max = max))

    @Test
    fun `down at the floor stays at the floor`() = assertEquals(1, VolumeKnob.target(current = 1, delta = -1, max = max))

    @Test
    fun `a volume muted from the panel is not raised by a turn down`() =
        assertEquals(0, VolumeKnob.target(current = 0, delta = -1, max = max))

    @Test
    fun `up from muted starts at zero`() = assertEquals(1, VolumeKnob.target(current = 0, delta = 1, max = max))

    @Test
    fun `an out-of-range current is clamped before stepping`() =
        assertEquals(15, VolumeKnob.target(current = 40, delta = 1, max = max))

    @Test
    fun `a stream with no steps is left alone`() = assertEquals(5, VolumeKnob.target(current = 5, delta = 1, max = 0))

    @Test
    fun `turned up past the top it knocks twice, so the ear hears there is no more`() =
        assertEquals(2, VolumeKnob.knocksAgainstEnd(up = true))

    @Test
    fun `turned down at the floor it knocks once, as before`() =
        assertEquals(1, VolumeKnob.knocksAgainstEnd(up = false))
}
