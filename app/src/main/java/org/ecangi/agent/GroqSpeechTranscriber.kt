package org.ecangi.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.coroutines.coroutineContext

/** Single contiguous WAV upload: up to 120 seconds of PCM16/16kHz/mono. */
class GroqSpeechTranscriber {
    suspend fun transcribe(pcm: File, apiKey: String, language: String): String =
        withContext(Dispatchers.IO) {
            require(apiKey.isNotBlank()) { "Groq API key is required" }
            require(pcm.isFile && pcm.length() > 0L) { "Recording is missing or empty" }
            require(pcm.length() <= 3_840_000L) { "Recording exceeds 120-second limit" }
            require(pcm.length() % 2L == 0L) { "Invalid PCM sample alignment" }
            val code = when {
                language.startsWith("ar") -> "ar"
                language.startsWith("fr") -> "fr"
                else -> "en"
            }
            val boundary = "Ignacio-${UUID.randomUUID()}"
            val conn = URL("https://api.groq.com/openai/v1/audio/transcriptions")
                .openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 20_000
                conn.readTimeout = 120_000
                conn.doOutput = true
                conn.setRequestProperty("Authorization", "Bearer $apiKey")
                conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                conn.outputStream.buffered().use { out ->
                    fun field(name: String, value: String) {
                        out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
                    }
                    field("model", "whisper-large-v3-turbo")
                    field("language", code)
                    field("response_format", "json")
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"voice.wav\"\r\nContent-Type: audio/wav\r\n\r\n".toByteArray())
                    writeWavHeader(out, pcm.length().toInt())
                    pcm.inputStream().buffered().use { input ->
                        val buffer = ByteArray(32768)
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            out.write(buffer, 0, count)
                        }
                    }
                    out.write("\r\n--$boundary--\r\n".toByteArray())
                }
                coroutineContext.ensureActive()
                val status = conn.responseCode
                val body = (if (status in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                coroutineContext.ensureActive()
                if (status !in 200..299) {
                    throw IllegalStateException("Transcription HTTP $status")
                }
                JSONObject(body).optString("text").trim()
            } finally {
                conn.disconnect()
            }
        }

    private fun writeWavHeader(out: OutputStream, bytes: Int) {
        fun ascii(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun le16(v: Int) { out.write(v and 255); out.write((v ushr 8) and 255) }
        fun le32(v: Int) { for (shift in 0..24 step 8) out.write((v ushr shift) and 255) }
        ascii("RIFF"); le32(36 + bytes); ascii("WAVEfmt ")
        le32(16); le16(1); le16(1); le32(16000); le32(32000); le16(2); le16(16)
        ascii("data"); le32(bytes)
    }
}
