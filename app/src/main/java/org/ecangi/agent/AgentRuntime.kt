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
            .put("model", "llama-3.3-70b-versatile")
            .put("temperature", 0.2)
            .put("messages", turns)
        val response = service.complete("Bearer $key", request.toString()).execute()
        if (!response.isSuccessful) throw IllegalStateException("Groq HTTP ${response.code()}")
        val json = JSONObject(response.body() ?: error("Empty Groq response"))
        return json.getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content")
    }
}

data class AgentResult(val answer: String, val steps: List<String>)

class AgentRuntime(private val transport: GroqTransport = GroqTransport()) {
    // Bounded planning and tool use. No shell, arbitrary network, or destructive actions.
    fun execute(key: String, goal: String): AgentResult {
        require(goal.isNotBlank())
        val planPrompt = JSONArray()
            .put(turn("system", "You are Ignacio AI agent. Return a JSON object with a steps array of strings. " +
                "Create 1 to 4 concise, safe, actionable reasoning steps for the user goal. " +
                "Do not claim to have executed external actions."))
            .put(turn("user", goal))
        val planText = transport.ask(key, planPrompt)
        val steps = try {
            val raw = planText.substringAfter("{").substringBeforeLast("}")
            val arr = JSONObject("{$raw}").getJSONArray("steps")
            (0 until minOf(arr.length(), 4)).map { arr.getString(it).take(500) }
        } catch (_: Exception) {
            listOf("Analyze the goal and provide an evidence-aware response")
        }
        val toolResult = "Local UTC time: ${Instant.now()}. Available local tool: clock only."
        val turns = JSONArray()
            .put(turn("system", "You are Ignacio AI agent. Execute the user's request by reasoning over the " +
                "provided plan and local tool result. Do not claim that outside systems were accessed. " +
                "Ask for authorization before consequential external actions. Distinguish completed from proposed steps."))
            .put(turn("user", "Goal: $goal\nPlan:\n${steps.joinToString("\n")}\nTool result: $toolResult"))
        return AgentResult(transport.ask(key, turns), steps)
    }

    private fun turn(role: String, content: String): JSONObject =
        JSONObject().put("role", role).put("content", content)
}
