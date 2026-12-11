package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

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
    fun escalate(why: String) { deep = true; reason = why.take(200) }

    /** Called by the model; it changes nothing outside this request. */
    class Tool : NativeTool {
        override val definition = ToolDefinition(NAME,
            "Switch this request to deep thinking. Call it once, first, when the request needs careful reasoning: " +
                "multi-step analysis, planning, comparing options, a decision, a tricky or ambiguous question, or " +
                "understanding what the owner really needs beyond his words. Never for simple questions, small talk " +
                "or a plain phone action.",
            JSONObject("""{"type":"object","properties":{"reason":{"type":"string","description":"Why this request needs depth, in a few words"}},"required":["reason"]}"""))

        override suspend fun execute(arguments: JSONObject): String {
            val state = kotlin.coroutines.coroutineContext[Key]
            state?.escalate(arguments.optString("reason"))
            return JSONObject().put("mode", if (state != null) "deep" else "unavailable").put("method", METHOD).toString()
        }
    }

    companion object Key : CoroutineContext.Key<DeepThinking> {
        const val NAME = "think_deeply"
        /** The strongest model first; the fast one in thinking mode if the strong one is not offered. */
        val MODELS = listOf("deepseek-v4-pro", "deepseek-flash")
        const val MAX_TOKENS = 16384

        const val METHOD = "Deep mode is on for this request. You are his personal agent and he is your only user. " +
            "Answer the question in his LAST message; earlier topics of the conversation are background only. Before you answer: " +
            "1) say to yourself what he really needs, including what he did not say but clearly expects; " +
            "2) only if the question concerns him, his people or his projects, connect what you know about them (connect_dots); " +
            "never bring in unrelated memories or old reports; " +
            "3) consider at least two ways to see the problem, the non-obvious one included, and the consequences of each; " +
            "4) look for the gap or mistake in your own answer and fix it; " +
            "5) then answer plainly: the conclusion first, short, in his language, with sources where facts need them; " +
            "never describe your own process (memory, searching, these steps)."

        /**
         * Pure: the request body for thinking mode. DeepSeek requires every earlier assistant turn that called tools
         * to carry reasoning_content once thinking is on; turns made before the switch get an empty one.
         */
        fun decorate(body: JSONObject): JSONObject {
            body.put("thinking", JSONObject().put("type", "enabled")).put("reasoning_effort", "high").put("max_tokens", MAX_TOKENS)
            val messages = body.optJSONArray("messages") ?: JSONArray()
            for (i in 0 until messages.length()) {
                val m = messages.optJSONObject(i) ?: continue
                if (m.optString("role") == "assistant" && m.has("tool_calls") && !m.has("reasoning_content")) m.put("reasoning_content", "")
            }
            return body
        }
    }
}
