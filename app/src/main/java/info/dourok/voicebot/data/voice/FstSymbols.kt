package info.dourok.voicebot.data.voice

import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.Writer
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val FST_MAGIC = 2125659606
private const val SYMTAB_MAGIC = 2125658996
private const val HAS_ISYMBOLS = 1
private const val HAS_OSYMBOLS = 2
private const val MAX_STRING_BYTES = 1 shl 20

/**
 * Reads the output symbol table (the word list) out of a binary OpenFst file, falling back to the
 * input table. Stops after the tables, so a 24 MB Gr.fst is never read past its header.
 * Vosk's small models carry no words.txt: the vocabulary only lives inside Gr.fst.
 */
fun readFstWords(input: InputStream): List<Pair<String, Long>> {
    val d = DataInputStream(input)
    if (d.readI32() != FST_MAGIC) throw IOException("not an OpenFst file")
    d.readString(); d.readString() // fst type, arc type
    d.readI32() // version
    val flags = d.readI32()
    d.skipFully(32) // properties, start, numstates, numarcs
    val isymbols = if (flags and HAS_ISYMBOLS != 0) d.readSymbolTable() else emptyList()
    val osymbols = if (flags and HAS_OSYMBOLS != 0) d.readSymbolTable() else emptyList()
    return osymbols.ifEmpty { isymbols }
}

fun writeWordsTxt(words: List<Pair<String, Long>>, out: Writer) {
    for ((word, key) in words) out.write("$word $key\n")
}

private fun DataInputStream.readSymbolTable(): List<Pair<String, Long>> {
    if (readI32() != SYMTAB_MAGIC) throw IOException("bad symbol table magic")
    readString() // name
    readI64() // available key
    val n = readI64()
    if (n < 0 || n > Int.MAX_VALUE) throw IOException("bad symbol count $n")
    val out = ArrayList<Pair<String, Long>>(minOf(n, 1_000_000L).toInt())
    for (i in 0 until n) {
        val word = readString()
        out += word to readI64()
    }
    return out
}

private fun DataInputStream.readLe(n: Int): ByteBuffer {
    val b = ByteArray(n)
    readFully(b)
    return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
}

private fun DataInputStream.readI32(): Int = readLe(4).int

private fun DataInputStream.readI64(): Long = readLe(8).long

private fun DataInputStream.readString(): String {
    val len = readI32()
    if (len < 0 || len > MAX_STRING_BYTES) throw IOException("bad string length $len")
    val b = ByteArray(len)
    readFully(b)
    return String(b, Charsets.UTF_8)
}

private fun DataInputStream.skipFully(n: Int) = readFully(ByteArray(n))
