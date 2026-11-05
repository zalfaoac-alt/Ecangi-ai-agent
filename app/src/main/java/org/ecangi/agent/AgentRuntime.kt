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

class AgentRuntime(
    private val transport: GroqTransport = GroqTransport(),
    private val tools: AgentToolRegistry
) {
    fun execute(key: String, goal: String, history: List<ChatLine> = emptyList()): AgentResult {
        require(key.isNotBlank() && goal.isNotBlank())
        val context = history.takeLast(20).joinToString("\n") { "${it.role}: ${it.content.take(2000)}" }
        val planning = JSONArray()
            .put(turn("system", "You are Ignacio AI agent. Return ONLY JSON {\"steps\":[\"step 1\",\"step 2\"]}. Plan actionable subtasks, with no false execution claims."))
            .put(turn("user", "Conversation:\n$context\nGoal: $goal"))
        val planText = transport.ask(key, planning)
        val steps = runCatching {
            val json = parseObject(planText)
            val arr = json.getJSONArray("steps")
            (0 until minOf(arr.length(), 12)).map { arr.getString(it).take(500) }
        }.getOrDefault(listOf(goal))
        val observations = mutableListOf<String>()
        for ((index, step) in steps.withIndex()) {
            val decision = JSONArray()
                .put(turn("system", "Choose ONE local tool for the current step, or none. Return ONLY JSON {\"tool\":\"clock|notes|none\",\"input\":\"JSON string for notes, otherwise empty\"}. Never invent tools. Notes save changes local data; only use when user explicitly asks to save information. Available:\n${tools.descriptions()}"))
                .put(turn("user", "Goal: $goal\nStep: $step\nPrior results:\n${observations.joinToString("\n").take(6000)}"))
            val action = runCatching { parseObject(transport.ask(key, decision)) }.getOrNull()
            val name = action?.optString("tool", "none") ?: "none"
            val result = if (name == "none") "No local tool needed" else {
                val input = action?.optString("input", "") ?: ""
                val outcome = tools.invoke(ToolCall(name, input))
                "Tool ${outcome.name} success=${outcome.success}: ${outcome.output.take(2000)}"
            }
            observations.add("${index + 1}. $step => $result")
        }
        val response = JSONArray()
            .put(turn("system", "You are Ignacio AI agent. Answer based only on actual observations. Separate completed actions from proposed actions. Never imply external access or task execution without evidence."))
            .put(turn("user", "Goal: $goal\nConversation:\n$context\nExecution log:\n${observations.joinToString("\n").take(12000)}"))
        return AgentResult(transport.ask(key, response), observations)
    }

    private fun parseObject(text: String): JSONObject {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        require(start >= 0 && end > start) { "Expected JSON response from model" }
        return JSONObject(text.substring(start, end + 1))
    }

    private fun turn(role: String, content: String): JSONObject =
        JSONObject().put("role", role).put("content", content)
}
