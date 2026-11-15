package org.ecangi.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import retrofit2.Retrofit
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import retrofit2.Call
import retrofit2.converter.scalars.ScalarsConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.POST
import retrofit2.http.Url
import okhttp3.Request

interface GeminiService {
    @Headers("Content-Type: application/json")
    @POST
    fun generate(@Url url: String, @Header("x-goog-api-key") key: String, @Body body: String): Call<String>
}

/** Gemini API provider; no claims about free quota or guaranteed availability. */
class GeminiProvider : ChatTransport {
    private val service = Retrofit.Builder()
        .client(OkHttpClient.Builder().connectTimeout(7, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS).build())
        .baseUrl("https://generativelanguage.googleapis.com/")
        .addConverterFactory(ScalarsConverterFactory.create())
        .build().create(GeminiService::class.java)

    private val discoveryClient = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()

    private fun discoverModel(key: String): String {
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=100")
            .header("x-goog-api-key", key).get().build()
        discoveryClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw ProviderHttpException(response.code, "Gemini")
            val models = JSONObject(response.body?.string() ?: error("Empty Gemini models list"))
                .getJSONArray("models")
            val eligible = (0 until models.length()).map { models.getJSONObject(it) }
                .filter { obj ->
                    val methods = obj.optJSONArray("supportedGenerationMethods") ?: JSONArray()
                    (0 until methods.length()).any { methods.optString(it) == "generateContent" }
                }.map { it.optString("name") }
                .filter { it.startsWith("models/gemini-") &&
                    !it.contains("embedding", true) && !it.contains("tts", true) }
            return eligible.firstOrNull { it.contains("flash", true) && !it.contains("preview", true) }
                ?: eligible.firstOrNull { !it.contains("preview", true) }
                ?: eligible.firstOrNull()
                ?: error("No Gemini generateContent model available")
        }
    }

    override fun ask(key: String, turns: JSONArray): String {
        require(key.isNotBlank()) { "Gemini API key required" }
        val contents = JSONArray()
        for (i in 0 until turns.length()) {
            val turn = turns.getJSONObject(i)
            val role = if (turn.optString("role") == "assistant") "model" else "user"
            val raw = turn.optString("content")
            val marker = "[IGNACIO_IMAGE_JPEG_BASE64]"
            val markerIndex = raw.indexOf(marker)
            val parts = JSONArray()
            if (markerIndex >= 0) {
                val image = raw.substring(markerIndex + marker.length).trim()
                require(image.matches(Regex("[A-Za-z0-9+/=]+")) && image.length < 4_000_000) {
                    "Invalid or oversized image attachment"
                }
                val prompt = raw.substring(0, markerIndex).trim().ifBlank { "Describe this image." }
                parts.put(JSONObject().put("text", prompt))
                parts.put(JSONObject().put("inline_data",
                    JSONObject().put("mime_type", "image/jpeg").put("data", image)))
            } else {
                parts.put(JSONObject().put("text", raw))
            }
            contents.put(JSONObject().put("role", role).put("parts", parts))
        }
        val body = JSONObject()
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("temperature", 0.1)
                .put("responseMimeType", "application/json"))
        val model = discoverModel(key)
        val response = service.generate("v1beta/$model:generateContent", key, body.toString()).execute()
        if (!response.isSuccessful) {
            response.errorBody()?.close()
            throw ProviderHttpException(response.code(), "Gemini")
        }
        val root = JSONObject(response.body() ?: error("Empty Gemini response"))
        val candidates = root.optJSONArray("candidates") ?: error("No Gemini candidates")
        check(candidates.length() > 0) { "No Gemini response" }
        return candidates.getJSONObject(0).getJSONObject("content")
            .getJSONArray("parts").getJSONObject(0).getString("text")
    }
}

class ProviderSettings(private val context: Context) {
    private val prefs = context.getSharedPreferences("ignacio-provider-v1", Context.MODE_PRIVATE)
    fun selected(): String = prefs.getString("selected_provider", prefs.getString("selected", "groq")) ?: "groq"
    fun select(provider: String) {
        require(provider in setOf("groq", "gemini", "openrouter", "cloudflare", "deepseek"))
        check(prefs.edit().putString("selected_provider", provider).putString("selected", provider).commit())
    }
    fun enabled(provider: String): Boolean =
        prefs.getBoolean("enabled_$provider", true)
    fun setEnabled(provider: String, enabled: Boolean) {
        require(provider in setOf("groq", "gemini", "openrouter", "cloudflare", "deepseek"))
        check(prefs.edit().putBoolean("enabled_$provider", enabled).commit())
    }
    fun unrestrictedSearch(): Boolean = prefs.getBoolean("searxng_search", false)
    fun setUnrestrictedSearch(value: Boolean) { check(prefs.edit().putBoolean("searxng_search", value).commit()) }
    fun selfCritique(): Boolean = prefs.getBoolean("self_critique", false)
    fun setSelfCritique(value: Boolean) { check(prefs.edit().putBoolean("self_critique", value).commit()) }
    fun tavilyKey(): String = GroqKeyStore(context, "tavily").read()
    fun key(context: Context): String = GroqKeyStore(context, selected()).read()
    fun transport(): ChatTransport = SmartRouter(context)
}
