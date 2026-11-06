package org.ecangi.agent

import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.CancellationException

/** Groq Whisper transcription of PCM16 mono 16kHz, split into bounded WAV uploads. */
class GroqSpeechTranscriber {
    fun transcribe(pcm: File, apiKey: String, language: String, isCancelled: () -> Boolean = { false }): String {
        require(apiKey.isNotBlank()) { "Groq API key is required for transcription" }
        val code = when {
            language.startsWith("ar") -> "ar"
            language.startsWith("fr") -> "fr"
            else -> "en"
        }
        val results = mutableListOf<String>()
        // 60 seconds * 16,000 samples * 2 bytes. Never load the full recording into memory.
        val chunkSize = 1_920_000
        pcm.inputStream().buffered().use { source ->
            val buffer = ByteArray(chunkSize)
            while (true) {
                if (isCancelled()) throw CancellationException("Voice session cancelled")
                var size = 0
                while (size < buffer.size) {
                    if (isCancelled()) throw CancellationException("Voice session cancelled")
                    val n = source.read(buffer, size, buffer.size - size)
                    if (n < 0) break
                    size += n
                }
                if (size == 0) break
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
                        writeWavHeader(out, size)
                        out.write(buffer, 0, size)
                        out.write("\r\n--$boundary--\r\n".toByteArray())
                    }
                    if (isCancelled()) throw CancellationException("Voice session cancelled")
                    val status = conn.responseCode
                    val body = (if (status in 200..299) conn.inputStream else conn.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (status !in 200..299) throw IllegalStateException("Transcription HTTP $status: ${body.take(200)}")
                    val text = JSONObject(body).optString("text").trim()
                    if (isCancelled()) throw CancellationException("Voice session cancelled")
                    if (text.isNotEmpty()) results.add(text)
                } finally {
                    conn.disconnect()
                }
                if (size < chunkSize) break
            }
        }
        return results.joinToString(" ")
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
