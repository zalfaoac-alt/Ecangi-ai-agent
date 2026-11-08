package org.ecangi.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * PCM16 mono, 16 kHz -> one WAV multipart stream; no intermediate WAV file.
 * The OkHttp call is cancelled when its owning coroutine is cancelled.
 */
class GroqSpeechTranscriber {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    suspend fun transcribe(pcm: File, apiKey: String, language: String): String =
        withContext(Dispatchers.IO) {
            require(apiKey.isNotBlank()) { "Groq API key required" }
            require(pcm.isFile && pcm.length() in 2L..3_840_000L && pcm.length() % 2L == 0L) {
                "PCM must be nonempty, aligned and at most 120 seconds"
            }
            val code = when {
                language.startsWith("ar", ignoreCase = true) -> "ar"
                language.startsWith("fr", ignoreCase = true) -> "fr"
                else -> "en"
            }
            val wav = object : RequestBody() {
                override fun contentType() = "audio/wav".toMediaType()
                override fun contentLength(): Long = 44L + pcm.length()
                override fun writeTo(sink: okio.BufferedSink) {
                    val bytes = pcm.length().toInt()
                    val header = java.io.ByteArrayOutputStream(44)
                    fun ascii(value: String) = header.write(value.toByteArray(Charsets.US_ASCII))
                    fun le16(value: Int) {
                        header.write(value and 255)
                        header.write((value ushr 8) and 255)
                    }
                    fun le32(value: Int) {
                        for (shift in 0..24 step 8) header.write((value ushr shift) and 255)
                    }
                    ascii("RIFF"); le32(bytes + 36); ascii("WAVEfmt ")
                    le32(16); le16(1); le16(1); le32(16000); le32(32000)
                    le16(2); le16(16); ascii("data"); le32(bytes)
                    sink.write(header.toByteArray())
                    pcm.inputStream().use { input ->
                        val buffer = ByteArray(32768)
                        while (true) {
                            if (Thread.currentThread().isInterrupted) throw IOException("Upload interrupted")
                            val read = input.read(buffer)
                            if (read < 0) break
                            sink.write(buffer, 0, read)
                        }
                    }
                }
            }
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", "voice.wav", wav)
                .addFormDataPart("model", "whisper-large-v3-turbo")
                .addFormDataPart("language", code)
                .addFormDataPart("response_format", "json")
                .build()
            val request = Request.Builder()
                .url("https://api.groq.com/openai/v1/audio/transcriptions")
                .header("Authorization", "Bearer $apiKey")
                .post(body)
                .build()
            suspendCancellableCoroutine<String> { continuation ->
                val call = client.newCall(request)
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                    override fun onResponse(call: Call, response: Response) {
                        response.use {
                            try {
                                if (!it.isSuccessful) throw IOException("Groq transcription HTTP ${it.code}")
                                val text = JSONObject(it.body?.string().orEmpty()).optString("text").trim()
                                if (continuation.isActive) continuation.resume(text)
                            } catch (e: Exception) {
                                if (continuation.isActive) continuation.resumeWithException(e)
                            }
                        }
                    }
                })
            }
        }
}
