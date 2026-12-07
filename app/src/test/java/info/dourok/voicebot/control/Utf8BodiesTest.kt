package info.dourok.voicebot.control

import fi.iki.elonen.NanoHTTPD
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

class Utf8BodiesTest {

    private val server = object : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            session.readBodiesAsUtf8()
            val body = HashMap<String, String>()
            session.parseBody(body)
            return newFixedLengthResponse(Response.Status.OK, "text/plain; charset=utf-8", body["postData"])
        }
    }

    @Before fun start() = server.start()
    @After fun stop() = server.stop()

    private fun post(contentType: String?, body: String, charset: java.nio.charset.Charset = Charsets.UTF_8): String {
        val c = URL("http://127.0.0.1:${server.listeningPort}/api/media/play").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        if (contentType != null) c.setRequestProperty("Content-Type", contentType)
        c.outputStream.use { it.write(body.toByteArray(charset)) }
        return c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
    }

    private val song = """{"items":[{"title":"NHỮNG BÀI TÂN CỔ HAY NHẤT","artist":"Nguyễn Võ"}]}"""

    @Test
    fun `a JSON body without a charset keeps its Vietnamese`() {
        // What Mytube's cast service sends: the R1 showed "NH���NG B��I T��N C���".
        assertEquals(song, post("application/json", song))
    }

    @Test
    fun `a body that names its charset is read in it`() {
        assertEquals("café", post("text/plain; charset=ISO-8859-1", "café", Charsets.ISO_8859_1))
        assertEquals(song, post("application/json; charset=utf-8", song))
    }
}
