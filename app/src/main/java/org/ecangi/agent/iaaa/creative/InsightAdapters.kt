package org.ecangi.agent.iaaa.creative

import org.ecangi.agent.cleanv2.FilePickerHelper
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ask
import org.ecangi.agent.iaaa.composio.ComposioRun
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.json.JSONArray
import org.json.JSONObject

/** DeepSeek (the owner's chosen model) as an idea generator. It may see the full brief, like any normal turn. */
class LlmCandidateProvider(
    private val name: String,
    private val provider: LLMProvider,
    /** Another service that answered in its place: the result names who really took part. */
    private val instead: () -> String? = { null },
    private val ready: () -> Boolean = { true }
) : CandidateProvider {
    override val id: String get() = instead() ?: name
    override fun available() = ready()
    override suspend fun propose(prompt: GenerationPrompt): List<RawCandidate> {
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", prompt.system + " Write every text field in language code '${prompt.answerLanguage}'."))
            .put(JSONObject().put("role", "user").put("content", prompt.brief))
        val reply = provider.ask(messages).plainTextOrNull() ?: return emptyList()
        return InsightParsing.candidates(reply)
    }
}

/**
 * Gemini as a second, independent generator. It receives only the owner-origin public brief,
 * never owner facts or memory, with secrets masked, exactly the limit OutboundPolicy sets for a second company.
 */
class GeminiCandidateProvider(
    private val generate: suspend (String) -> String,
    private val ready: () -> Boolean
) : CandidateProvider {
    override val id = "gemini"
    override val usesPublicBrief = true
    override fun available() = ready()
    override suspend fun propose(prompt: GenerationPrompt): List<RawCandidate> {
        if (prompt.publicBrief.isBlank()) return emptyList()
        val text = OutboundPolicy.clean(prompt.publicBrief)
        val body = JSONObject()
            .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text",
                prompt.system + " Write every text field in language code '${prompt.answerLanguage}'."))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .toString()
        val reply = FilePickerHelper.visionTextFromResponse(generate(body)).trim()
        return if (reply.isEmpty()) emptyList() else InsightParsing.candidates(reply)
    }
}

/** The app's own web_search and read_web_page tools, so masking, safe fetching and the source ledger all stay in force. */
class ToolWebResearch(
    private val search: NativeTool,
    private val read: NativeTool,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val limits: InsightConfig = InsightConfig()
) : WebResearch {
    override suspend fun search(query: String): List<SearchHit>? =
        InsightParsing.searchHits(search.execute(JSONObject().put("query", query)))

    private val privateQueries = Mutex()
    private var privateSearchDenied = false

    /**
     * The existing foreground approval UI must consent to the exact masked query. No private-derived query is silently
     * sent. The owner's answer and the network each have their own limit: an answer after the first cannot send
     * anything, and a quick answer does not lengthen the second. No answer counts as a refusal for this request.
     */
    override suspend fun searchPrivate(query: String): List<SearchHit>? = privateQueries.withLock {
        if (privateSearchDenied || !attended()) return@withLock null
        val authorization = coroutineContext[ComposioRun]?.authorization ?: return@withLock null
        val masked = OutboundPolicy.forSearch(query.trim())
        if (masked.length !in 2..MAX_QUERY_LENGTH) return@withLock null
        val args = JSONObject().put("query", masked)
        val exact = args.toString()
        coroutineContext.ensureActive()
        val call = NativeToolCall(java.util.UUID.randomUUID().toString(), "web_search", exact)
        val accepted = withTimeoutOrNull(limits.approvalWaitMs) { authorization.approved(call, args) } == true
        coroutineContext.ensureActive()
        if (!accepted || !attended() || args.toString() != exact) {
            privateSearchDenied = true
            return@withLock null
        }
        withTimeoutOrNull(limits.callTimeoutMs) { search(masked) }
    }

    private suspend fun attended(): Boolean =
        !SelfCheckBoundary.effectsBlocked(coroutineContext) &&
            coroutineContext[PhoneIntents.UnattendedKey] == null &&
            !coroutineContext[PhoneIntents.Owner]?.text.isNullOrBlank() && !ScreenPolicy.stopped.get()

    override suspend fun read(url: String): PageText? =
        InsightParsing.pageText(read.execute(JSONObject().put("url", url)), url, now())

    private companion object {
        const val MAX_QUERY_LENGTH = 200
    }
}

/** The owner's approvals and ratings, kept in his own explicit memory. They only order ideas; they never decide what is true or allowed. */
class MemoryFeedbackStore(private val memory: SovereignMemory) : FeedbackStore {
    override suspend fun record(feedback: OwnerFeedback) {
        val value = JSONObject().put("m", feedback.mechanismKey).put("c", feedback.contextKey)
        feedback.approved?.let { value.put("approved", it) }
        feedback.usefulness?.let { value.put("usefulness", it) }
        feedback.feasibility?.let { value.put("feasibility", it) }
        feedback.risk?.let { value.put("risk", it) }
        memory.remember("$PREFIX${feedback.mechanismKey.take(120)} | ${feedback.contextKey.take(60)}", value.toString())
    }

    override suspend fun weight(mechanismKey: String, contextKey: String): Double =
        snapshot().weight(mechanismKey, contextKey)

    /** A bounded review can reuse one coherent feedback snapshot without repeatedly reading owner memory. */
    internal suspend fun snapshot(): FeedbackStore {
        val local = InMemoryFeedbackStore()
        for (e in memory.recallAll().filter { it.key.startsWith(PREFIX) }) {
            val o = try { JSONObject(e.value) } catch (_: Exception) { continue }
            local.record(OwnerFeedback(o.optString("m"), o.optString("c"),
                if (o.has("approved")) o.optBoolean("approved") else null,
                if (o.has("usefulness")) o.optInt("usefulness") else null,
                if (o.has("feasibility")) o.optInt("feasibility") else null,
                if (o.has("risk")) o.optInt("risk") else null))
        }
        return local
    }

    companion object { const val PREFIX = "insight_feedback: " }
}
