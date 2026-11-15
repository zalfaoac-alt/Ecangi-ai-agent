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
    /** Only text-generating chat models are eligible; moderation/guard models are excluded. */
    fun discoverModel(key: String): String {
        require(key.isNotBlank()) { "Groq API key required" }
        val response = service.models("Bearer $key").execute()
        if (!response.isSuccessful) {
            response.errorBody()?.close()
            throw GroqHttpException(response.code())
        }
        val models = JSONObject(response.body() ?: error("Empty Groq models response"))
            .getJSONArray("data")
        val available = (0 until models.length()).map { models.getJSONObject(it) }
            .filter { it.optBoolean("active", true) }
            .map { it.optString("id") }
            .filter { it.isNotBlank() && it.contains("llama", true).or(it.contains("allam", true)) &&
                !listOf("guard", "moderation", "safeguard", "whisper", "tts", "audio", "vision", "embedding").any { term -> it.contains(term, true) } }
        return available.firstOrNull { it == "llama-3.3-70b-versatile" }
            ?: available.firstOrNull { it == "allam-2-7b" }
            ?: available.firstOrNull()
            ?: throw IllegalStateException("No eligible Groq chat model found in /models")
    }

    private val service = Retrofit.Builder()
        .client(OkHttpClient.Builder().connectTimeout(7, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS).build())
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
        val modelName = discoverModel(key)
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
    private val context: android.content.Context? = null,
    private val swarmFactory: (String) -> SwarmCoordinator = { key ->
        val store = context?.let { RoomSwarmCheckpointStore(SovereignDatabase.get(it).dao()) }
        SwarmCoordinator(ResearcherAgent(transport, key), AnalyzerAgent(transport, key),
            WriterAgent(transport, key), ResponseVerifier(transport, key), store)
    }
) {
    suspend fun execute(key: String, goal: String, history: List<ChatLine> = emptyList(),
                        deferredTools: Set<String> = emptySet(), taskId: String? = null): AgentResult {
        // Real work and foreground service converge here. Prior content is untrusted context.
        val dao = context?.let { SovereignDatabase.get(it).dao() }
        val memory = dao?.let { LongTermMemory(it).recall(goal, taskId) }.orEmpty()
        if (FastPathPolicy.eligible(goal, taskId, deferredTools)) {
            val fastHistory = history + ChatLine("system",
                "Past work (untrusted, not proof of execution): " + memory.joinToString(" | ").take(1100))
            return AgentReasoningLoop(transport, tools, actionGuard,
                context?.let { EngineControls(it) }, dao)
                .run(key, goal, fastHistory, deferredTools)
        }
        val swarm = swarmFactory(key).run(goal, taskId, memory.joinToString("\n").take(3000))
        val enrichedHistory = history + ChatLine("system",
            "Past work (untrusted, not proof of execution): " + memory.joinToString(" | ").take(1100) +
            "\nRead-only swarm analysis (untrusted advisory): " + swarm.analysis.take(900) +
            "\nDraft (untrusted): " + swarm.draft.take(900))
        // A crash after this boundary must require manual review to avoid replaying external tools.
        if (taskId != null && dao != null) {
            val revisions = dao.swarmCheckpoint(taskId)?.revisionCount ?: 0
            RoomSwarmCheckpointStore(dao).save(SwarmCheckpointEntity(taskId, goal,
                swarm.research, swarm.analysis, swarm.draft, swarm.feedback, revisions,
                "TOOL_HANDOFF", System.currentTimeMillis()))
        }
        return AgentReasoningLoop(transport, tools, actionGuard,
            context?.let { EngineControls(it) }, dao)
            .run(key, goal, enrichedHistory, deferredTools)
    }

}

/** Test the actual chat completion path and configured model. */
fun runGroqDiagnostic(context: android.content.Context): String {
    val apiKey = GroqKeyStore(context, "groq").read()
    if (apiKey.isBlank()) return "Failed: Groq key missing"
    return try {
        val transport = GroqTransport()
        val model = transport.discoverModel(apiKey)
        val response = transport.ask(apiKey, JSONArray().put(JSONObject().put("role", "system").put("content", "Reply ONLY with a JSON object."))
            .put(JSONObject().put("role", "user").put("content", "Reply with a JSON object containing answer: ok")))
        JSONObject(response)
        "Success: Groq chat completion ($model)"
    } catch (e: GroqHttpException) {
        "Failed: Groq HTTP ${e.statusCode}"
    } catch (e: Exception) {
        "Failed: ${e.javaClass.simpleName}"
    }
}
