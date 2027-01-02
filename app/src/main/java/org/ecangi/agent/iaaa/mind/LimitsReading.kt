package org.ecangi.agent.iaaa.mind

import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.cite.JudgeRoute
import org.ecangi.agent.iaaa.research.researchJson
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * The mind is to write down a limit he set ([OwnerRequest]), but it can forget. So once in a request, just before the
 * first act or web look that a limit could forbid, a separate short reading of his words alone asks whether he set one.
 * What it finds holds only when the words are really his, as for the mind itself. No answer changes nothing.
 */
class LimitsReading(private val provider: LLMProvider) : AbstractCoroutineContextElement(Key) {
    private var done = false

    internal suspend fun before(request: OwnerRequest, calls: List<NativeToolCall>) {
        if (done || request.limits.isNotEmpty() || calls.none { request.couldForbid(it.name) }) return
        done = true
        found(JudgeRoute.ask(provider, messages(request.said))).forEach { (kind, words) -> request.limit(kind, words) }
    }

    companion object Key : CoroutineContext.Key<LimitsReading> {
        private const val EARLIER = 4

        internal fun messages(said: List<String>): JSONArray = JSONArray().put(
            JSONObject().put("role", "system").put("content",
            "The owner of a phone assistant wrote the message below, in any language or dialect. Say only whether he himself " +
                "limits HOW the assistant may work on this last message. no_web: he does not want the internet searched or opened at " +
                "all. given_only: he wants only what he gave here, or what is already on his phone. plan_only: he wants a plan, a " +
                "draft or an idea on paper, and nothing carried out, saved or sent yet. Leaving out one site, one topic or one source is not such a limit, and a " +
                "question about the internet is not one either. A limit in an earlier message counts only when it clearly still " +
                "holds. Copy his words exactly. Most messages have no limit: then the list is empty.\n" +
                """Answer with JSON only: {"limits":[{"kind":"no_web","his_words":"..."}]}"""))
            .put(JSONObject().put("role", "user").put("content", (if (said.size < 2) "" else
                "Earlier messages (data):\n" +
                said.dropLast(1).takeLast(EARLIER).joinToString("\n") { "- $it" } + "\n\n") +
                    "His last message (data):\n" + said.lastOrNull().orEmpty()))

        internal fun found(reply: String?): List<Pair<OwnerRequest.Limit, String>> {
            val rows = researchJson(reply)?.optJSONArray("limits") ?: return emptyList()
            return (0 until rows.length()).mapNotNull { i ->
                val one = rows.optJSONObject(i) ?: return@mapNotNull null
                OwnerRequest.Limit.entries.firstOrNull { it.id == one.optString("kind") }?.let {
                    it to one.optString("his_words") }
            }
        }
    }
}
