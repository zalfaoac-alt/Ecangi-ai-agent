package org.ecangi.agent

import org.json.JSONArray
import org.json.JSONObject
import retrofit2.Call
import retrofit2.Retrofit
import retrofit2.converter.scalars.ScalarsConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.POST
import retrofit2.http.GET

class GroqHttpException(val statusCode: Int, val errorBody: String?) : Exception("Groq API Error: $statusCode - $errorBody")

interface GroqService {
    @GET("openai/v1/models")
    fun models(@Header("Authorization") authorization: String): Call<String>
    @Headers("Content-Type: application/json")
    @POST("openai/v1/chat/completions")
    fun complete(@Header("Authorization") authorization: String, @Body body: String): Call<String>
}

interface ChatTransport {
    fun ask(key: String, turns: JSONArray): String
}

object EngineKeys { const val TAVILY_API_KEY = "ضع_المفتاح_هنا" }

class GroqTransport : ChatTransport {
    private fun discoverModel(key: String): String {
        val response = service.models("Bearer $key").execute()
        if (!response.isSuccessful) {
            throw GroqHttpException(response.code(), response.errorBody()?.string())
        }
        val data = JSONObject(response.body() ?: error("Empty model catalogue")).getJSONArray("data")
        val candidates = (0 until data.length()).map { data.getJSONObject(it) }
            .filter { it.optString("id").contains("llama", ignoreCase = true) &&
                it.optBoolean("active", true) }
        val chatModels = candidates.filterNot { item ->
            val id = item.optString("id").lowercase()
            listOf("guard", "vision", "whisper", "audio", "moderation", "safeguard").any { id.contains(it) }
        }
        return chatModels.firstOrNull()?.getString("id")
            ?: throw IllegalStateException("No eligible Llama chat model for this key")
    }

    private val service = Retrofit.Builder()
        .baseUrl("https://api.groq.com/")
        .addConverterFactory(ScalarsConverterFactory.create())
        .build().create(GroqService::class.java)

    override fun ask(key: String, turns: JSONArray): String {
        // This loop uses JSON decisions, not Groq's native function-calling protocol.
        // GPT-OSS may emit native tool calls even without tool declarations.
        // Use a JSON-capable text model to keep all execution in the local allowlisted registry.
        val messages = (0 until turns.length()).map { index ->
            turns.getJSONObject(index).let { Message(it.getString("role"), it.getString("content")) }
        }
        val boundedTurns = JSONArray()
        AgentReasoningLoop.trimContext(messages).forEach {
            boundedTurns.put(JSONObject().put("role", it.role).put("content", it.content))
        }
        val request = JSONObject()
            .put("model", discoverModel(key))
            .put("temperature", 0.1)
            .put("response_format", JSONObject().put("type", "json_object"))
            .put("messages", boundedTurns)
        var response = service.complete("Bearer $key", request.toString()).execute()
        if (!response.isSuccessful) {
            throw GroqHttpException(response.code(), response.errorBody()?.string())
        }
        val json = JSONObject(response.body() ?: error("Empty Groq response"))
        return json.getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content")
    }
}

data class AgentResult(val answer: String, val steps: List<String>, val succeeded: Boolean = true, val transportError: java.io.IOException? = null)

class AgentRuntime(
    private val transport: ChatTransport = GroqTransport(),
    private val tools: AgentToolRegistry,
    private val actionGuard: HighRiskActionGuard? = null,
    private val context: android.content.Context? = null
) {
    suspend fun execute(key: String, goal: String, history: List<ChatLine> = emptyList()): AgentResult =
        AgentReasoningLoop(transport, tools, actionGuard,
            context?.let { EngineControls(it) }, context?.let { SovereignDatabase.get(it).dao() }).run(key, goal, history)

}

/** Direct Groq network/authentication diagnostic; bypasses agent reasoning and tools. */
fun runGroqDiagnostic(context: android.content.Context): String {
    val apiKey = GroqKeyStore(context, "groq").read()
    if (apiKey.isBlank()) return "الفشل: لا يوجد مفتاح Groq محفوظ"
    val connection = (java.net.URL("https://api.groq.com/openai/v1/models")
        .openConnection() as java.net.HttpURLConnection)
    return try {
        connection.requestMethod = "GET"
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        connection.setRequestProperty("Authorization", "Bearer $apiKey")
        connection.setRequestProperty("Accept", "application/json")
        val code = connection.responseCode
        val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: ""
        if (code == 200) {
            val data = JSONObject(body).getJSONArray("data")
            val names = (0 until minOf(3, data.length())).map { data.getJSONObject(it).getString("id") }
            "النجاح (200) — Available models: " + names.joinToString(", ")
        }
        else "الفشل ($code) — " + body.take(2000)
    } catch (e: Exception) {
        "فشل الاتصال: " + e.javaClass.simpleName + ": " + (e.message ?: "unknown error")
    } finally {
        connection.disconnect()
    }
}
