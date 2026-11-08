package org.ecangi.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import retrofit2.Retrofit
import retrofit2.Call
import retrofit2.converter.scalars.ScalarsConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.POST

interface GeminiService {
    @Headers("Content-Type: application/json")
    @POST("v1beta/models/gemini-2.5-flash:generateContent")
    fun generate(@Header("x-goog-api-key") key: String, @Body body: String): Call<String>
}

/** Gemini API provider; no claims about free quota or guaranteed availability. */
class GeminiProvider : ChatTransport {
    private val service = Retrofit.Builder()
        .baseUrl("https://generativelanguage.googleapis.com/")
        .addConverterFactory(ScalarsConverterFactory.create())
        .build().create(GeminiService::class.java)

    override fun ask(key: String, turns: JSONArray): String {
        require(key.isNotBlank()) { "Gemini API key required" }
        val contents = JSONArray()
        for (i in 0 until turns.length()) {
            val turn = turns.getJSONObject(i)
            val role = if (turn.optString("role") == "assistant") "model" else "user"
            val part = JSONObject().put("text", turn.optString("content"))
            contents.put(JSONObject().put("role", role)
                .put("parts", JSONArray().put(part)))
        }
        val body = JSONObject()
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("temperature", 0.1)
                .put("responseMimeType", "application/json"))
        val response = service.generate(key, body.toString()).execute()
        check(response.isSuccessful) {
            "Gemini HTTP ${response.code()}: ${response.errorBody()?.string()?.take(500)}"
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
    fun selected(): String {
        val stored = prefs.getString("selected", null)
        if (stored == "groq") return "groq"
        if (stored == "gemini") {
            val groqKey = GroqKeyStore(context, "groq").read()
            val geminiKey = GroqKeyStore(context, "gemini").read()
            if (groqKey.isNotBlank() && geminiKey.isBlank()) {
                select("groq")
                return "groq"
            }
            return "gemini"
        }
        return "groq"
    }
    fun select(provider: String) {
        require(provider == "gemini" || provider == "groq")
        check(prefs.edit().putString("selected", provider).commit())
    }
    fun key(context: Context): String = GroqKeyStore(context, selected()).read()
    fun transport(): ChatTransport = if (selected() == "gemini") GeminiProvider() else GroqTransport()
}
