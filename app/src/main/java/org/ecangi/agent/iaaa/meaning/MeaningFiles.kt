package org.ecangi.agent.iaaa.meaning

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.ecangi.agent.iaaa.awaitCancellable

/** The three files of the meaning model: fetched once, each proved by its fingerprint before it is used. */
internal class MeaningFiles(private val dir: File, private val parts: List<Part> = PARTS, client: OkHttpClient =
    OkHttpClient()) {
    data class Part(val name: String, val url: String, val size: Long, val sha256: String)

    private val http = client.newBuilder().followSslRedirects(false).connectTimeout(CONNECT, TimeUnit.SECONDS)
        .readTimeout(READ, TimeUnit.SECONDS).build()

    fun file(name: String) = File(dir, name)
    val ready: Boolean get() = parts.all { file(it.name).length() == it.size }
    val total: Long get() = parts.sumOf { it.size }
    val here: Long get() = parts.sumOf { p -> file(p.name).length().takeIf { it == p.size } ?: partial(p).length() }
    private fun partial(p: Part) = File(dir, p.name + ".part")

    /** Goes on from where an earlier try ended. Throws [IOException] when the network or the site fails. */
    suspend fun fetch(progress: (Long) -> Unit = {}) {
        ready(dir.isDirectory || dir.mkdirs()) { "no place for the model" }
        ready(dir.usableSpace >= total - here + SPARE) { "not enough free space on the phone" }
        for (p in parts) if (file(p.name).length() != p.size) {
            one(p, progress)
            val got = partial(p)
            val right = sha256(got) == p.sha256
            if (!right) got.delete()
            ready(right) { "${p.name} is not the file that was expected" }
            ready(got.renameTo(file(p.name))) { "${p.name} could not be kept" }
        }
    }

    private fun ready(yes: Boolean, why: () -> String) { if (!yes) throw IOException(why()) }

    private suspend fun one(p: Part, progress: (Long) -> Unit) {
        val got = partial(p)
        if (got.length() > p.size) got.delete()
        val start = got.length()
        if (start == p.size) return
        val request = Request.Builder().url(p.url).apply { if (start > 0) header("Range", "bytes=$start-") }.build()
        http.awaitCancellable(request) { response ->
            ready(response.isSuccessful) { "HTTP ${response.code}" }
            val body = response.body ?: throw IOException("empty reply")
            // A site that ignores the range sends the whole file again.
            FileOutputStream(got, response.code == PARTIAL).use { out -> body.byteStream().use { input ->
                val buffer = ByteArray(BUFFER); var size = if (response.code == PARTIAL) start else 0L
                while (true) {
                    val n = input.read(buffer); if (n < 0) break
                    size += n
                    ready(size <= p.size) { "${p.name} is larger than expected" }
                    out.write(buffer, 0, n); progress(here)
                }
            } }
        }
        ready(got.length() == p.size) { "${p.name} came incomplete" }
    }

    fun remove() { dir.listFiles().orEmpty().filter { f -> parts.any { f.name == it.name || f.name == it.name +
        ".part" } }.forEach { it.delete() } }

    companion object {
        private const val CONNECT = 20L
        private const val READ = 60L
        private const val PARTIAL = 206
        private const val BUFFER = 1 shl 16
        private const val SPARE = 300L * 1024 * 1024
        private const val HEX = 16

        /**
         * One fixed revision, so what was tested is what comes. Chosen on 1 Jan 2027 by a trial of five models on 48
         * invented questions.
         */
        private const val FROM = "https://huggingface.co/onnx-community/embeddinggemma-300m-ONNX/resolve/5090578d9565bb06545b4552f76e6bc2c93e4a66/"
        const val MODEL = "model_q4.onnx"
        const val PIECES = "tokenizer.model"
        val PARTS = listOf(
            Part(PIECES, FROM + PIECES, 4_689_074, "1299c11d7cf632ef3b4e11937501358ada021bbdf7c47638d13c0ee982f2e79c"),
            Part(MODEL, FROM + "onnx/" + MODEL, 519_322,
                "ad1dfee81a70f7944b9b9d1cc6e48075b832881cf33fab2f2b248be78f3f0043"),
            Part("model_q4.onnx_data", FROM + "onnx/model_q4.onnx_data", 196_725_760,
                "599962c3143b040de2dd05e5975be3e9091dd067cacc6a8f7186e3203bab9e02"))

        internal fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val b = ByteArray(BUFFER)
                while (true) {
                    val n = input.read(b)
                    if (n < 0) break
                    digest.update(b, 0, n)
                }
            }
            return digest.digest().joinToString("") { (it.toInt() and 0xFF).toString(HEX).padStart(2, '0') }
        }
    }
}
