package org.ecangi.agent.iaaa

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit

/** Opt-in image description; no API key is bundled or logged. */
class GeminiImageReader(private val context: Context, private val apiKey: () -> String) {
    private val client = OkHttpClient.Builder().callTimeout(90, TimeUnit.SECONDS).build()

    suspend fun describe(uri: Uri): String = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        val mime = context.contentResolver.getType(uri).orEmpty()
        require(mime in setOf("image/jpeg", "image/png", "image/webp"))
        val key = apiKey().trim()
        require(key.isNotEmpty()) { "Gemini API key missing; configure it in Settings" }
        val limit = 4 * 1024 * 1024
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) require(it.getLong(0) in 1..limit.toLong())
        }
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(out.size() + n <= limit) { "Image exceeds 4 MB" }
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        } ?: error("Cannot open image")
        val parts = JSONArray()
            .put(JSONObject().put("text", "Describe this image accurately, extract visible text, and identify uncertainties. Do not guess identities or hidden details."))
            .put(JSONObject().put("inline_data", JSONObject()
                .put("mime_type", mime).put("data", Base64.getEncoder().encodeToString(bytes))))
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent")
            .header("x-goog-api-key", key)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Gemini image request HTTP ${response.code}" }
            val json = JSONObject(response.body?.string() ?: error("Empty Gemini response"))
            val candidates = json.getJSONArray("candidates")
            val resultParts = candidates.getJSONObject(0).getJSONObject("content").getJSONArray("parts")
            val description = (0 until resultParts.length()).joinToString("\n") {
                resultParts.getJSONObject(it).optString("text")
            }.trim().take(12000)
            check(description.isNotEmpty()) { "No image description returned" }
            description
        }
    }
}
