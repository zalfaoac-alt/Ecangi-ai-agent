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
            .put("response_format", JSONObject().put("type", "json_object"))
            .put("messages", turns)
        var response = service.complete("Bearer $key", request.toString()).execute()
        if (!response.isSuccessful && response.code() == 400) {
            val details = response.errorBody()?.string()?.take(1200).orEmpty()
            if (details.contains("json_validate_failed")) {
                // Some supported models occasionally emit non-JSON text under JSON mode.
                // Retry once without provider-enforced formatting; the local reasoning
                // loop still parses and validates decisions before executing any tool.
                request.remove("response_format")
                response = service.complete("Bearer $key", request.toString()).execute()
            } else {
                throw IllegalStateException("Groq HTTP ${response.code()}: $details")
            }
        }
        if (!response.isSuccessful) {
            val details = response.errorBody()?.string()?.take(1200).orEmpty()
            throw IllegalStateException("Groq HTTP ${response.code()}: $details")
        }
        val json = JSONObject(response.body() ?: error("Empty Groq response"))
        return json.getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content")
    }
}

data class AgentResult(val answer: String, val steps: List<String>, val succeeded: Boolean = true, val transportError: java.io.IOException? = null)

class AgentRuntime(
    private val transport: ChatTransport = GroqTransport(),
    private val tools: AgentToolRegistry
) {
    suspend fun execute(key: String, goal: String, history: List<ChatLine> = emptyList()): AgentResult =
        AgentReasoningLoop(transport, tools).run(key, goal, history)

    private fun parsePlan(raw: String): List<ExecutionStep> {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        require(start >= 0 && end > start) { "Model did not return a JSON object" }
        val json = JSONObject(raw.substring(start, end + 1))
        val arr = json.getJSONArray("steps")
        require(arr.length() in 1..12) { "Step count must be between 1 and 12" }
        val result = mutableListOf<ExecutionStep>()
        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            val id = item.getInt("id")
            require(id == i + 1) { "Step ids must be consecutive starting at 1" }
            val action = StepAction.valueOf(item.getString("action"))
            val args = item.getJSONObject("arguments")
            when (action) {
                StepAction.NOTE_SAVE -> {
                    val text = args.getString("text")
                    require(text.isNotBlank() && text.length <= 4000) { "Invalid NOTE_SAVE text" }
                }
                else -> require(args.length() == 0) { "Unexpected arguments for $action" }
            }
            result.add(ExecutionStep(id, action, args))
        }
        return result
    }

    private fun turn(role: String, content: String): JSONObject =
        JSONObject().put("role", role).put("content", content)
}
