package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.cleanv2.FilePickerHelper
import org.json.JSONArray
import org.json.JSONObject
import org.ecangi.agent.iaaa.ProviderErrors.Kind
import kotlin.coroutines.coroutineContext

/**
 * A configured Gemini can give a restricted text answer on eligible failures, never when a tool is
 * required or credentials are denied. If Gemini fails, the original primary failure is preserved.
 */
class GeminiFallbackProvider(
    val primary: LLMProvider,
    private val gemini: suspend (String) -> String,
    private val geminiReady: () -> Boolean
) : LLMProvider {
    companion object {
        const val NOTE = "DeepSeek is unavailable right now, so you answer without web search or tools."

        /** Pure: the backup notice, added by Eagle itself (not left to the model), in the owner's language. */
        fun banner(lang: String) = when (lang) {
            "ar" -> "⚠️ رد احتياطي من Gemini بدون بحث (DeepSeek غير متاح الآن)."
            "fr" -> "⚠️ Réponse de secours de Gemini, sans recherche (DeepSeek indisponible)."
            else -> "⚠️ Backup answer from Gemini, without search (DeepSeek unavailable)."
        }

        /** Pure: puts the banner on the answer, inside Eagle's JSON reply when there is one. */
        fun withBanner(text: String, lang: String): String {
            val bare = text.trim().removePrefix("```json").removePrefix("```JSON").removePrefix("```").removeSuffix("```").trim()
            val json = runCatching { JSONObject(bare) }.getOrNull()
            fun clean(s: String) = listOf("ar", "fr", "en").fold(s) { acc, l -> acc.replace(banner(l), "") }.trim()  // never twice
            return if (json != null && json.has("answer")) json.put("answer", banner(lang) + "\n\n" + clean(json.optString("answer"))).toString()
                else banner(lang) + "\n\n" + clean(text)
        }

        /** Pure: OpenAI-style messages → a Gemini request (system text, then user/model turns; tool results as text). */
        fun request(all: JSONArray): String {
            val messages = org.ecangi.agent.iaaa.governance.OutboundPolicy.forFallback(all)  // never wider than allowed
            val system = StringBuilder(NOTE)
            val contents = JSONArray()
            for (i in 0 until messages.length()) {
                val m = messages.optJSONObject(i) ?: continue
                val content = m.optString("content").takeIf { it.isNotBlank() && it != "null" } ?: continue
                when (m.optString("role")) {
                    // The owner's memory never goes to a second company, even in a backup answer.
                    "system" -> if (!content.contains(org.ecangi.agent.iaaa.deepmemory.DeepMemory.MARKER)) system.append("\n\n").append(content)
                    "assistant" -> contents.put(turn("model", content))
                    // Tool results can hold private data (calendar, notifications, memory): they never go to a second company.
                    "tool" -> contents.put(turn("user", "(A tool result is hidden in this backup answer.)"))
                    else -> contents.put(turn("user", content))
                }
            }
            return JSONObject().put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                .put("contents", contents).toString()
        }

        /** A successful HTTP response is not the same as a completed candidate. */
        internal fun finishedCandidate(raw: String): ModelTurn? {
            val first = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0) ?: return null
            return when (first.optString("finishReason")) {
                "STOP" -> FilePickerHelper.visionTextFromResponse(raw).takeIf { it.isNotBlank() }
                    ?.let { ModelTurn(it, finishReason = "stop") }
                "MAX_TOKENS", "CONTINUATION" -> ModelTurn(null, finishReason = "length")
                else -> null // blocked, malformed, unknown, or still generating: never emit its text
            }
        }

        private fun turn(role: String, text: String) =
            JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", text)))

        /**
         * Billing and quota permit the existing configured text fallback. Server/timeout only after this
         * request's primary retry budget, not after unrelated failures on another conversation or branch.
         */
        fun fallsBack(e: Throwable, transientSoFar: Int = TRANSIENT_TRIES): Boolean {
            val failure = ProviderErrors.classify(e)
            if (failure.vendor == ProviderErrors.Vendor.GEMINI) return false
            return when (failure.kind) {
                Kind.BILLING, Kind.RATE_LIMIT -> true
                Kind.SERVER, Kind.TIMEOUT -> transientSoFar >= TRANSIENT_TRIES
                else -> false
            }
        }
        const val TRANSIENT_TRIES = ModelTransportRetry.MAX_RETRIES
    }

    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn = try {
        primary.complete(messages, tools, toolChoice)
    } catch (e: Exception) {
        val attempts = coroutineContext[ModelTransportRetry.Attempt]?.retries ?: 0
        if (toolChoice == "required" || !fallsBack(e, attempts) || !geminiReady()) throw e
        val candidate = try { finishedCandidate(gemini(request(messages))) }
            catch (c: CancellationException) { throw c } catch (_: Exception) { throw e }
        if (candidate == null) throw e
        if (candidate.finishReason == "length") candidate else {
            // The owner's own words (not a format-retry prompt) decide the notice's language.
            val owner = kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner]?.text
                ?: (messages.length() - 1 downTo 0).mapNotNull { messages.optJSONObject(it) }.firstOrNull { it.optString("role") == "user" }?.optString("content")
            candidate.copy(content = withBanner(requireNotNull(candidate.content), ToolLimitEnding.languageOf(owner.orEmpty())))
        }
    }
}
