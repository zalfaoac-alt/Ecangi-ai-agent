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

class GroqHttpException(val statusCode: Int, val errorBody: String?) : Exception("Groq API Error: $statusCode - $errorBody")

interface GroqService {
    @Headers("Content-Type: application/json")
    @POST("openai/v1/chat/completions")
    fun complete(@Header("Authorization") authorization: String, @Body body: String): Call<String>
}

interface ChatTransport {
    fun ask(key: String, turns: JSONArray): String
}

class GroqTransport : ChatTransport {
    private val service = Retrofit.Builder()
        .baseUrl("https://api.groq.com/")
        .addConverterFactory(ScalarsConverterFactory.create())
        .build().create(GroqService::class.java)

    override fun ask(key: String, turns: JSONArray): String {
        // This loop uses JSON decisions, not Groq's native function-calling protocol.
        // GPT-OSS may emit native tool calls even without tool declarations.
        // Use a JSON-capable text model to keep all execution in the local allowlisted registry.
        val request = JSONObject()
            .put("model", "openai/gpt-oss-120b")
            .put("temperature", 0.1)
            .put("tool_choice", "none")
            .put("messages", turns)
        val response = service.complete("Bearer $key", request.toString()).execute()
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
    private val actionGuard: HighRiskActionGuard? = null
) {
    suspend fun execute(key: String, goal: String, history: List<ChatLine> = emptyList()): AgentResult =
        AgentReasoningLoop(transport, tools, actionGuard).run(key, goal, history)

}

/** Diagnostic only: checks Groq authentication and a minimal completion without agent tools. */
fun runGroqDiagnostic(apiKey: String): String {
    if (apiKey.isBlank()) return "No saved Groq API key."
    fun request(method: String, endpoint: String, payload: String? = null): Pair<Int, String> {
        val connection = (java.net.URL(endpoint).openConnection() as java.net.HttpURLConnection)
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.setRequestProperty("Authorization", "Bearer $apiKey")
            connection.setRequestProperty("Accept", "application/json")
            if (payload != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val body = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            return status to body.take(8000)
        } finally {
            connection.disconnect()
        }
    }
    return try {
        val (modelsStatus, modelsBody) = request("GET", "https://api.groq.com/openai/v1/models")
        if (modelsStatus != 200) {
            "GET /models HTTP $modelsStatus\\nError Body: $modelsBody"
        } else {
            val payload = JSONObject()
                .put("model", "openai/gpt-oss-120b")
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Say OK")))
                .toString()
            val (chatStatus, chatBody) = request("POST", "https://api.groq.com/openai/v1/chat/completions", payload)
            "GET /models HTTP $modelsStatus\\nPOST /chat/completions HTTP $chatStatus\\n" +
                (if (chatStatus in 200..299) "Response Body: " else "Error Body: ") + chatBody
        }
    } catch (e: Exception) {
        "Groq diagnostic transport error: ${e.javaClass.simpleName}: ${e.message}"
    }
}
