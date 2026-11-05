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
        val instructions = """
            You are a structured task planner, not the executor.
            Output ONLY valid JSON with this exact schema:
            {"steps":[{"id":1,"action":"CLOCK_READ","arguments":{}},
                      {"id":2,"action":"NOTE_SAVE","arguments":{"text":"exact user-requested text"}},
                      {"id":3,"action":"NOTE_READ","arguments":{}},
                      {"id":4,"action":"RESPOND","arguments":{}}]}
            Allowed actions: CLOCK_READ, NOTE_SAVE, NOTE_READ, RESPOND.
            Use only actions needed for the user request, in dependency order.
            For saving notes, preserve the requested note text exactly, without normalization.
            Do not claim any tool was executed. Do not invent other action types.
            For requests unsupported by local tools, use RESPOND only and explain limitations.
            Maximum 12 steps.
        """.trimIndent()
        val planResponse = transport.ask(key, JSONArray()
            .put(turn("system", instructions))
            .put(turn("user", "Conversation:\n$context\nCurrent request:\n$goal")))
        val steps = try {
            parsePlan(planResponse)
        } catch (e: Exception) {
            val detail = "PLAN_VALIDATION_FAILED: ${e.javaClass.simpleName}: ${e.message}"
            return AgentResult(detail, listOf(detail))
        }
        val dispatcher = DeterministicDispatcher(tools)
        val records = mutableListOf<StepRecord>()
        for (step in steps) {
            val record = dispatcher.execute(step)
            records.add(record)
            if (record.status == StepStatus.FAILED) {
                for (pending in steps.drop(records.size)) {
                    records.add(StepRecord(pending.id, pending.action, StepStatus.SKIPPED,
                        "Blocked by failed step ${record.id}"))
                }
                break
            }
        }
        val log = records.map {
            "Step ${it.id} action=${it.action} status=${it.status} detail=${it.detail}"
        }
        if (records.any { it.status == StepStatus.FAILED }) {
            return AgentResult("Execution stopped on mandatory tool failure. See verified step log.", log)
        }
        val answer = runCatching {
            transport.ask(key, JSONArray()
                .put(turn("system", "Report only actual execution log results. Never claim unobserved actions. Local tools are limited to clock and notes."))
                .put(turn("user", "Original request:\n$goal\nVerified execution log:\n${log.joinToString("\n").take(14000)}")))
        }.getOrElse { "Execution completed; final response generation failed: ${it.message}" }
        return AgentResult(answer, log)
    }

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
