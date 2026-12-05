package info.dourok.voicebot.domain.cast

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Fixtures are copied verbatim from the R1 while casting (`ps` and `dumpsys media.audio_flinger`). */
class CastSessionTest {

    private val ps =
        "system    209   1     80316 25412 ffffffff 00000000 S /system/bin/mediaserver\n"

    // Two tracks: the app's own idle track (pid 752, session 8) and the active cast track rendered by
    // mediaserver (pid 209, session 15).
    private val flinger = """
Output thread 0xb4a96008:
       0     no    752    3 00000001 00000003       8  12288 A 3 48000     0     0  1A5E2F69 0xb80c2200 0x0 0x008    575639
       1    yes    209    3 00000001 00000003      15   8192 A 3 48000     0     0  00008400 0xb80ba7e0 0x0 0x000         0
""".trimStart('\n')

    @Test
    fun `picks the active cast session owned by mediaserver`() {
        assertEquals(15, castPlaybackSession(ps + flinger + "__END__\n"))
    }

    @Test
    fun `reads output with CRLF line ends`() {
        assertEquals(15, castPlaybackSession((ps + flinger).replace("\n", "\r\n")))
    }

    @Test
    fun `null when there is no mediaserver line`() {
        assertNull(castPlaybackSession(flinger))
    }

    @Test
    fun `null when mediaserver has only an idle track (cast stopped)`() {
        val idleOnly = """
Output thread 0xb4a96008:
       1     no    209    3 00000001 00000003      15   8192 A 3 48000     0     0  00008400 0xb80ba7e0 0x0 0x000         0
""".trimStart('\n')
        assertNull(castPlaybackSession(ps + idleOnly))
    }

    @Test
    fun `ignores an active track that belongs to another process`() {
        val appActive = """
Output thread 0xb4a96008:
       0    yes    752    3 00000001 00000003       8  12288 A 3 48000     0     0  1A5E2F69 0xb80c2200 0x0 0x008    575639
""".trimStart('\n')
        assertNull(castPlaybackSession(ps + appActive))
    }
}
