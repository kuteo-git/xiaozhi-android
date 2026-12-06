package info.dourok.voicebot.data.voice

import android.content.Context
import android.util.Log
import info.dourok.voicebot.data.Settings
import info.dourok.voicebot.domain.voice.AppLog
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedWriter
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStreamWriter
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * The Vosk speech model for the "Ok Google" engine, fetched at runtime (40 MB, too big for the APK)
 * into filesDir/vosk. The `.ready` marker is written last and holds the URL it came from, so a
 * half-finished download or a changed URL is wiped and redone on the next start.
 */
object VoskModelStore {
    enum class Status(val wire: String) { MISSING("missing"), DOWNLOADING("downloading"), READY("ready"), FAILED("failed") }

    private const val TAG = "VoskModelStore"
    private const val MARKER = ".ready"
    private const val ATTEMPTS = 3

    @Volatile private var running = false
    @Volatile private var failed = false
    /** 0..100 while downloading, -1 when the server sent no length. */
    @Volatile var progress = 0
        private set
    private val waiters = ArrayList<(File?) -> Unit>()

    fun dir(context: Context) = File(context.filesDir, "vosk")

    fun status(context: Context): Status = when {
        running -> Status.DOWNLOADING
        isInstalled(context) -> Status.READY
        failed -> Status.FAILED
        else -> Status.MISSING
    }

    private fun isInstalled(context: Context): Boolean {
        val marker = File(dir(context), MARKER)
        return marker.isFile && marker.readText() == Settings.voskModelUrl
    }

    /** Calls [onDone] with the model directory once it is usable, or null when every attempt failed. */
    @Synchronized
    fun ensure(context: Context, onDone: (File?) -> Unit = {}) {
        if (!running && isInstalled(context)) { onDone(dir(context)); return }
        waiters += onDone
        if (running) return
        running = true
        failed = false
        progress = 0
        val app = context.applicationContext
        Thread({ install(app) }, "vosk-model").start()
    }

    private fun install(context: Context) {
        val url = Settings.voskModelUrl
        val dir = dir(context)
        var ok = false
        for (attempt in 1..ATTEMPTS) {
            try {
                dir.deleteRecursively()
                dir.mkdirs()
                download(context, url, dir)
                File(dir, MARKER).writeText(url)
                ok = true
                break
            } catch (e: Exception) {
                Log.e(TAG, "attempt $attempt failed: ${e.message}", e)
                AppLog.e("Tải model Vosk lần $attempt lỗi: ${e.message}")
                if (attempt < ATTEMPTS) Thread.sleep(attempt * 5000L)
            }
        }
        if (!ok) dir.deleteRecursively()
        val done = synchronized(this) {
            running = false
            failed = !ok
            waiters.toList().also { waiters.clear() }
        }
        done.forEach { it(if (ok) dir else null) }
    }

    private fun download(context: Context, url: String, dir: File) {
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .withLetsEncryptRoot(context)
            .build()
        client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("empty body")
            val total = body.contentLength()
            var read = 0L
            progress = if (total > 0) 0 else -1
            val counted = object : FilterInputStream(body.byteStream()) {
                override fun read(): Int = super.read().also { if (it >= 0) count(1) }
                override fun read(b: ByteArray, off: Int, len: Int): Int =
                    super.read(b, off, len).also { if (it > 0) count(it) }
                private fun count(n: Int) {
                    read += n
                    if (total > 0) progress = (read * 100 / total).toInt().coerceAtMost(99)
                }
            }
            unzip(counted, dir)
        }
        stripFst(dir)
        progress = 100
    }

    /** Unzips with the archive's single top-level folder removed (vosk-model-xxx/am/... -> am/...). */
    private fun unzip(input: InputStream, dir: File) {
        val root = dir.canonicalPath + File.separator
        ZipInputStream(BufferedInputStream(input)).use { zip ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val entry = zip.nextEntry ?: break
                val rel = entry.name.substringAfter('/', "")
                if (rel.isEmpty()) continue
                val target = File(dir, rel)
                if (!target.canonicalPath.startsWith(root)) throw IOException("bad zip entry ${entry.name}")
                if (entry.isDirectory) { target.mkdirs(); continue }
                target.parentFile?.mkdirs()
                target.outputStream().use { out ->
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                }
            }
        }
    }

    /**
     * Vosk loads Gr.fst (24 MB on disk, resident while the model lives) only to get its word list.
     * With graph/words.txt beside it, grammar recognition is identical, so keep the words and drop the FST.
     */
    private fun stripFst(dir: File) {
        val gr = File(dir, "graph/Gr.fst")
        val words = File(dir, "graph/words.txt")
        if (gr.isFile && !words.isFile) {
            val list = gr.inputStream().buffered().use { readFstWords(it) }
            if (list.isEmpty()) throw IOException("Gr.fst has no symbol table")
            BufferedWriter(OutputStreamWriter(words.outputStream(), Charsets.UTF_8)).use { writeWordsTxt(list, it) }
        }
        if (!words.isFile) throw IOException("model has neither words.txt nor Gr.fst")
        gr.delete()
    }

    /**
     * Android 5.1 predates ISRG Root X1, which anchors alphacephei.com's Let's Encrypt chain, so the
     * default model URL fails validation there. Trust the system roots plus that one public root.
     */
    private fun OkHttpClient.Builder.withLetsEncryptRoot(context: Context): OkHttpClient.Builder {
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        val system = KeyStore.getInstance("AndroidCAStore").apply { load(null, null) }
        for (alias in system.aliases()) store.setCertificateEntry(alias, system.getCertificate(alias))
        context.assets.open("isrg_root_x1.pem").use {
            store.setCertificateEntry("isrg-root-x1", CertificateFactory.getInstance("X.509").generateCertificate(it))
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        val trust = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        return sslSocketFactory(ssl.socketFactory, trust)
    }
}
