package org.ecangi.agent

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import retrofit2.Call
import retrofit2.Retrofit
import retrofit2.converter.scalars.ScalarsConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.POST
import java.util.concurrent.TimeUnit

interface OpenRouterService {
    @Headers("Content-Type: application/json")
    @POST("api/v1/chat/completions")
    fun complete(
        @Header("Authorization") authorization: String,
        @Header("HTTP-Referer") referer: String,
        @Header("X-Title") title: String,
        @Body body: String
    ): Call<String>
}

/** Free-model router. Free models may change, rate-limit, or become unavailable. */
class OpenRouterProvider : ChatTransport {
    private val service = Retrofit.Builder()
        .baseUrl("https://openrouter.ai/")
        .client(OkHttpClient.Builder()
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build())
        .addConverterFactory(ScalarsConverterFactory.create())
        .build()
        .create(OpenRouterService::class.java)

    private val discoveryClient = OkHttpClient.Builder().connectTimeout(7, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS).build()

    private fun discoverModel(key: String): String {
        val request = Request.Builder().url("https://openrouter.ai/api/v1/models")
            .header("Authorization", "Bearer $key").get().build()
        discoveryClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw ProviderHttpException(response.code, "OpenRouter")
            val models = JSONObject(response.body?.string() ?: error("Empty OpenRouter models list"))
                .getJSONArray("data")
            val eligible = (0 until models.length()).map { models.getJSONObject(it) }
                .filter { it.optJSONObject("pricing")?.optString("prompt") == "0" &&
                    it.optJSONObject("pricing")?.optString("completion") == "0" }
                .map { it.optString("id") }.filter { it.isNotBlank() }
            return eligible.firstOrNull { it.endsWith(":free") }
                ?: eligible.firstOrNull()
                ?: error("No zero-priced OpenRouter model available")
        }
    }

    override fun ask(key: String, turns: JSONArray): String {
        require(key.isNotBlank()) { "OpenRouter API key required" }
        val bounded = JSONArray()
        val messages = (0 until turns.length()).map { index ->
            val item = turns.getJSONObject(index)
            Message(item.getString("role"), item.getString("content"))
        }
        AgentReasoningLoop.trimContext(messages).forEach { message ->
            bounded.put(JSONObject()
                .put("role", message.role)
                .put("content", message.content))
        }
        // The free router selects a currently available free model.
        val request = JSONObject()
            .put("model", discoverModel(key))
            .put("temperature", 0.1)
            .put("response_format", JSONObject().put("type", "json_object"))
            .put("messages", bounded)
        val response = service.complete(
            "Bearer $key",
            "https://github.com/zalfaoac-alt/Ecangi-ai-agent",
            "Ignacio AI agent",
            request.toString()
        ).execute()
        if (!response.isSuccessful) {
            response.errorBody()?.close()
            throw ProviderHttpException(response.code(), "OpenRouter")
        }
        val root = JSONObject(response.body() ?: error("Empty OpenRouter response"))
        val message = root.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
        val answer = message.optString("content")
        check(answer.isNotBlank()) { "Empty OpenRouter completion" }
        return answer
    }
}
