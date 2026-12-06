package info.dourok.voicebot.data.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.StringWriter
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FstSymbolsTest {
    private class Le {
        val out = ByteArrayOutputStream()
        fun i32(v: Int) = apply { out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()) }
        fun i64(v: Long) = apply { out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()) }
        fun str(s: String) = apply { val b = s.toByteArray(); i32(b.size); out.write(b) }
        fun table(vararg e: Pair<String, Long>) = apply {
            i32(2125658996); str("syms"); i64(e.size.toLong()); i64(e.size.toLong())
            e.forEach { str(it.first); i64(it.second) }
        }
        fun header(flags: Int) = apply {
            i32(2125659606); str("vector"); str("standard"); i32(2); i32(flags)
            repeat(4) { i64(0) }
        }
        fun stream() = ByteArrayInputStream(out.toByteArray())
    }

    @Test fun readsOutputSymbolsAndSkipsInputTable() {
        val fst = Le().header(3).table("<eps>" to 0L, "wrong" to 1L).table("<eps>" to 0L, "google" to 7L, "são" to 9L)
        assertEquals(listOf("<eps>" to 0L, "google" to 7L, "são" to 9L), readFstWords(fst.stream()))
    }

    @Test fun fallsBackToInputSymbolsWhenThereAreNoOutputSymbols() {
        val fst = Le().header(1).table("<eps>" to 0L, "okay" to 3L)
        assertEquals(listOf("<eps>" to 0L, "okay" to 3L), readFstWords(fst.stream()))
    }

    @Test fun writesOneWordAndKeyPerLine() {
        val w = StringWriter()
        writeWordsTxt(listOf("<eps>" to 0L, "google" to 7L), w)
        assertEquals("<eps> 0\ngoogle 7\n", w.toString())
    }

    @Test fun rejectsAFileThatIsNotAnFst() {
        assertThrows(IOException::class.java) { readFstWords(Le().i32(1234).i32(0).stream()) }
    }
}
