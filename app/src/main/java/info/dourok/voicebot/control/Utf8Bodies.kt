package info.dourok.voicebot.control

import fi.iki.elonen.NanoHTTPD.IHTTPSession

/**
 * Makes [IHTTPSession.parseBody] read a body that names no charset as UTF-8. NanoHTTPD 2.3.1 reads
 * it as US-ASCII, so every byte of a Vietnamese letter became a U+FFFD: Mytube's cast sends
 * `application/json` with no charset, and the R1 showed "NH���NG B��I T��N C���" (2026-12-07).
 * JSON is UTF-8 by definition (RFC 8259); a body that names its charset keeps it.
 */
fun IHTTPSession.readBodiesAsUtf8() {
    val type = headers["content-type"]
    headers["content-type"] = when {
        type.isNullOrBlank() -> "text/plain; charset=utf-8"
        type.contains("charset=", ignoreCase = true) -> type
        else -> "$type; charset=utf-8"
    }
}
