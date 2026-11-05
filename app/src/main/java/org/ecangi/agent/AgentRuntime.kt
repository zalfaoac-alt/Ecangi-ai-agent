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
import java.time.Instant

interface GroqService {
    @Headers("Content-Type: application/json")
    @POST("openai/v1/chat/completions")
    fun complete(@Header("Authorization") authorization: String, @Body body: String): Call<String>
}

class GroqTransport {
    private val service = Retrofit.Builder()
        .baseUrl("https://api.groq.com/")
        .addConverterFactory(ScalarsConverterFactory.create())
        .build().create(GroqService::class.java)

    fun ask(key: String, turns: JSONArray): String {
        val request = JSONObject()
            .put("model", "openai/gpt-oss-20b")
            .put("temperature", 0.2)
            .put("messages", turns)
        val response = service.complete("Bearer $key", request.toString()).execute()
        if (!response.isSuccessful) {
            val details = response.errorBody()?.string()?.take(1200).orEmpty()
            throw IllegalStateException("Groq HTTP ${response.code()}: $details")
        }
        val json = JSONObject(response.body() ?: error("Empty Groq response"))
        return json.getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content")
    }
}

data class AgentResult(val answer: String, val steps: List<String>)

interface LocalAgentTool {
    val name: String
    fun run(input: String): String
}
class ClockTool : LocalAgentTool {
    override val name = "clock"
    override fun run(input: String): String = Instant.now().toString()
}
class AgentToolRegistry(tools: List<LocalAgentTool> = listOf(ClockTool())) {
    private val available = tools.associateBy { it.name }
    fun names(): Set<String> = available.keys
    fun invoke(name: String, input: String): String =
        requireNotNull(available[name]) { "Unknown local tool: $name" }.run(input)
}


class AgentRuntime(
    private val transport: GroqTransport = GroqTransport(),
    private val tools: AgentToolRegistry = AgentToolRegistry()
) {
    // Planning with conversational context and explicitly registered local tools.
    fun execute(key: String, goal: String, history: List<ChatLine> = emptyList()): AgentResult {
        require(goal.isNotBlank())
        val context = history.takeLast(20).joinToString("\n") { "${it.role}: ${it.content}" }
        val planPrompt = JSONArray()
            .put(turn("system", "You are Ignacio AI agent. Return a JSON object with a steps array of strings. " +
                "Create a detailed, prioritized, actionable plan appropriate to the user goal. " +
                "Do not claim to have executed external actions."))
            .put(turn("user", "Conversation context:\n$context\nCurrent goal: $goal"))
        val planText = transport.ask(key, planPrompt)
        val steps = try {
            val raw = planText.substringAfter("{").substringBeforeLast("}")
            val arr = JSONObject("{$raw}").getJSONArray("steps")
            (0 until arr.length()).map { arr.getString(it) }
        } catch (_: Exception) {
            listOf("Analyze the goal and provide an evidence-aware response")
        }
        val toolResult = "Available tools: ${tools.names().joinToString()}. Clock result: ${tools.invoke("clock", "")}."
        val turns = JSONArray()
            .put(turn("system", "You are Ignacio AI agent. Execute the user's request by reasoning over the " +
                "provided plan and local tool result. Do not claim that outside systems were accessed. " +
                "Ask for authorization before consequential external actions. Distinguish completed from proposed steps."))
            .put(turn("user", "Conversation context:\n$context\nCurrent goal: $goal\nPlan:\n${steps.joinToString("\n")}\nTool result: $toolResult"))
        return AgentResult(transport.ask(key, turns), steps)
    }

    private fun turn(role: String, content: String): JSONObject =
        JSONObject().put("role", role).put("content", content)
}
