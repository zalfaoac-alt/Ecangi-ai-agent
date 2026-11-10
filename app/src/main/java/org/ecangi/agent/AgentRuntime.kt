package org.ecangi.agent

import org.json.JSONArray
import org.json.JSONObject
import retrofit2.Call
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import retrofit2.Retrofit
import retrofit2.converter.scalars.ScalarsConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.POST
import retrofit2.http.GET

class GroqHttpException(val statusCode: Int) : Exception("Groq HTTP $statusCode")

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

class GroqTransport : ChatTransport {
    private val modelName = "llama-3.3-70b-versatile"

    private val service = Retrofit.Builder()
        .client(OkHttpClient.Builder().readTimeout(120, TimeUnit.SECONDS).callTimeout(130, TimeUnit.SECONDS).build())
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
            .put("model", modelName)
            .put("temperature", 0.1)
            .put("response_format", JSONObject().put("type", "json_object"))
            .put("messages", boundedTurns)
        var response = service.complete("Bearer $key", request.toString()).execute()
        if (!response.isSuccessful) {
            response.errorBody()?.close()
            throw GroqHttpException(response.code())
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
    suspend fun execute(key: String, goal: String, history: List<ChatLine> = emptyList(), deferredTools: Set<String> = emptySet()): AgentResult =
        AgentReasoningLoop(transport, tools, actionGuard,
            context?.let { EngineControls(it) }, context?.let { SovereignDatabase.get(it).dao() }).run(key, goal, history, deferredTools)

}

/** Test the actual chat completion path and configured model. */
fun runGroqDiagnostic(context: android.content.Context): String {
    val apiKey = GroqKeyStore(context, "groq").read()
    if (apiKey.isBlank()) return "Failed: Groq key missing"
    return try {
        GroqTransport().ask(apiKey, JSONArray().put(JSONObject().put("role", "user").put("content", "Reply with a JSON object containing answer: ok")))
        "Success: Groq chat completion"
    } catch (e: GroqHttpException) {
        "Failed: Groq HTTP ${e.statusCode}"
    } catch (e: Exception) {
        "Failed: ${e.javaClass.simpleName}"
    }
}
