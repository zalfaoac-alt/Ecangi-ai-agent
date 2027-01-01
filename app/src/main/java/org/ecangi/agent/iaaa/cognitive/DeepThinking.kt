package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

private const val REASON_LIMIT = 200

/**
 * Eagle's two speeds (owner's request, Dec 11 2026: quick wit for simple things, depth for hard ones).
 * Every request starts fast. The model itself decides when a request deserves depth, by calling [Tool]
 * ("think_deeply"); no word list decides it. From then on, for the rest of that request only, the provider
 * uses DeepSeek's thinking mode on its strongest model, and the model follows [METHOD].
 */
class DeepThinking : AbstractCoroutineContextElement(Key) {
    @Volatile var deep: Boolean = false
        private set
    @Volatile var reason: String = ""
        private set
    @Volatile internal var achieved: String? = null
        private set
    private var cutReplies = 0
    private var lastTry = false
    /** True from the extra call after two cut replies on: no further question may leave for this request. */
    @Volatile internal var lastCallUsed = false
        private set
    @Volatile internal var routeFailed = false
        private set

    fun escalate(why: String) {
        if (!routeFailed) { deep = true; reason = why.take(REASON_LIMIT) }
    }
    internal fun abandonDeep() { routeFailed = true; deep = false }
    internal fun completed(level: String) { achieved = level }

    /**
     * Thinking counts against the length limit, so a long thought can leave no room for the answer. Such a reply is
     * no completed deep answer. The first one goes back to the caller, who asks for a shorter answer; false from the
     * second one on.
     */
    @Synchronized internal fun accepts(turn: ModelTurn): Boolean {
        val cut = turn.finishReason == "length"
        if (cut) {
            cutReplies++
            achieved = null
            lastTry = cutReplies >= 2
            return !lastTry
        }
        lastTry = false
        // Tool calls are intermediate; an empty reply or one still asking for tools proves no deep final answer.
        return when {
            turn.toolCalls.isNotEmpty() -> { achieved = null; true }
            turn.content.isNullOrBlank() -> { achieved = null; false }
            else -> { completed(DEEP); true }
        }
    }

    /** True once, for the call that follows the second cut reply: the only extra one, whatever becomes of it. */
    @Synchronized internal fun takeLastTry(): Boolean = lastTry.also {
        lastCallUsed = lastCallUsed || it
        lastTry = false
    }

    internal fun fastMessages(messages: JSONArray): JSONArray {
        if (!routeFailed) return messages
        return JSONArray().put(JSONObject().put("role", "system").put("content",
            "Execution status: the requested deep-thinking route failed. This is a fast response. " +
                "Do not say or imply that deep thinking was completed. Answer the owner normally.")).also { result ->
            for (i in 0 until messages.length()) result.put(messages.get(i))
        }
    }

    /** The durable research journal restores native route authority as well as the model reply. */
    internal data class ReplayState(
        val deep: Boolean, val reason: String, val achieved: String?, val cutReplies: Int,
        val lastTry: Boolean, val lastCallUsed: Boolean, val routeFailed: Boolean
    )

    @Synchronized internal fun replayState(saved: ReplayState? = null): ReplayState {
        if (saved != null) {
            require(saved.cutReplies >= 0 && saved.reason.length <= REASON_LIMIT)
            deep = saved.deep; reason = saved.reason; achieved = saved.achieved
            cutReplies = saved.cutReplies; lastTry = saved.lastTry
            lastCallUsed = saved.lastCallUsed; routeFailed = saved.routeFailed
        }
        return ReplayState(deep, reason, achieved, cutReplies, lastTry, lastCallUsed, routeFailed)
    }

    /** Called by the model; it changes nothing outside this request. */
    class Tool : NativeTool {
        override val definition = ToolDefinition(NAME,
            "Switch this request to deep thinking. Call it once, first, when the request needs careful reasoning: " +
                "multi-step analysis, planning, comparing options, a decision, a tricky or ambiguous question, or " +
                "understanding what the owner really needs beyond his words. Never for simple questions, small talk " +
                "or a plain phone action.",
            JSONObject("""{"type":"object","properties":{"reason":{"type":"string","description":"Why this request needs depth, in a few words"},"research":{"type":"boolean","description":"true when the answer needs evidence from several sources on the web (facts, markets, studies, comparisons, current events)"},"subject":{"type":"string","description":"Only with research=true and only when his last message points to something said earlier in this conversation (this, the second one, the same for France): one full sentence naming it, taken from the conversation, never from memory or guesses. Otherwise leave it out"}},"required":["reason"]}"""))

        override suspend fun execute(arguments: JSONObject): String {
            val state = kotlin.coroutines.coroutineContext[Key]
            state?.escalate(arguments.optString("reason"))
            val method = if (arguments.opt("research") == true) METHOD + " " + RESEARCH else METHOD
            return JSONObject().put("mode", if (state?.deep == true) "deep" else "unavailable")
                .put("achieved", state?.achieved ?: JSONObject.NULL)
                .put("method", if (state?.deep == true) method else
                    "Deep mode is unavailable for this request; do not claim it was completed.").toString()
        }
    }

    companion object Key : CoroutineContext.Key<DeepThinking> {
        const val NAME = "think_deeply"
        internal const val DEEP = "deep"
        internal const val FAST = "fast"
        internal const val FALLBACK_MODEL = "fallback-model"
        /** The strongest model first; the fast one in thinking mode if the strong one is not offered. */
        val MODELS = listOf("deepseek-v4-pro", "deepseek-flash")
        const val MAX_TOKENS = 16384

        const val METHOD = "Deep mode was requested, not yet verified. You are his personal agent and he is your only user. " +
            "Answer the question in his LAST message; earlier topics of the conversation are background only. Before you answer: " +
            "1) say to yourself what he really needs, including what he did not say but clearly expects; " +
            "2) only if the question concerns him, his people or his projects, connect what you know about them (connect_dots); " +
            "never bring in unrelated memories or old reports; " +
            "3) consider at least two ways to see the problem, the non-obvious one included, and the consequences of each; " +
            "4) look for the gap or mistake in your own answer and fix it; " +
            "5) then answer plainly: the conclusion first, short, in his language, with sources where facts need them; " +
            "never describe your own process (memory, searching, these steps)."

        /** Brain layer 3: deep research inside the same request, decided by the model (no word list). */
        const val RESEARCH = "Deep research: split the question into 3-6 sub-questions; search each, and run at least one " +
            "search for evidence AGAINST the obvious answer; read at least 4 pages, primary sources first; note each figure's " +
            "date; compute ratios and changes with the arithmetic tool; then say where the sources agree, where they " +
            "contradict each other and why, and give a conclusion that is not merely the conventional one, with what would " +
            "change it. Every factual sentence must come from a page you read."

        /**
         * Pure: the request body for thinking mode. DeepSeek requires every earlier assistant turn to carry
         * reasoning_content once thinking is on and tools are offered; turns made before the switch, or by another
         * service, get an empty one.
         */
        fun decorate(body: JSONObject): JSONObject {
            body.put("thinking", JSONObject().put("type", "enabled")).put("reasoning_effort", "high").put("max_tokens", MAX_TOKENS)
            val messages = body.optJSONArray("messages") ?: JSONArray()
            for (i in 0 until messages.length()) {
                val m = messages.optJSONObject(i) ?: continue
                val needed = m.optString("role") == "assistant" && (body.has("tools") || m.has("tool_calls"))
                if (needed && !m.has("reasoning_content")) m.put("reasoning_content", "")
            }
            return body
        }
    }
}
