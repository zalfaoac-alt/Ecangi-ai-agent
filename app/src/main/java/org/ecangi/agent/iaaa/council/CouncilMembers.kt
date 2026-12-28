package org.ecangi.agent.iaaa.council

import android.content.Context
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.cleanv2.FilePickerHelper
import org.ecangi.agent.cleanv2.GeminiVisionClient
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ask
import org.json.JSONArray
import org.json.JSONObject

/** What a member said, and whether the provider itself stopped at its own output limit. */
internal data class Reply(val text: String, val providerCut: Boolean = false)

/** One model the council can ask. [ask] gets only the cleaned question; it has no tools and no memory. */
internal class CouncilMember(val name: String, val ask: suspend (String) -> Reply) {
    companion object {
        fun of(name: String, ask: suspend (String) -> String) = CouncilMember(name) { Reply(ask(it)) }

        const val SYSTEM = "You are one member of a panel of independent models. " +
            "Answer the question directly and briefly. Say plainly when you are unsure. " +
            "Reply in the language of the question. You have no tools, no web access and no memory of the asker."

        fun messages(question: String): JSONArray = JSONArray()
            .put(JSONObject().put("role", "system").put("content", SYSTEM))
            .put(JSONObject().put("role", "user").put("content", question))

        fun geminiBody(question: String): String = JSONObject()
            .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", question))))).toString()

        /** Pure: true when Gemini says it stopped because it ran out of output room. */
        fun geminiCut(raw: String): Boolean = runCatching {
            JSONObject(raw).getJSONArray("candidates").getJSONObject(0).optString("finishReason") == "MAX_TOKENS"
        }.getOrDefault(false)

        fun deepSeek(provider: LLMProvider) = CouncilMember("DeepSeek") { q ->
            // The factory's provider falls back to Gemini on failure; the council needs DeepSeek's own voice.
            val own = (provider as? GeminiFallbackProvider)?.primary ?: provider
            val turn = own.ask(messages(q))
            Reply(turn.content.orEmpty(), turn.finishReason == "length")
        }

        fun gemini(client: GeminiVisionClient) = CouncilMember("Gemini") { q ->
            val raw = client.generate(geminiBody(q))
            Reply(FilePickerHelper.visionTextFromResponse(raw), geminiCut(raw))
        }

        fun production(context: Context): List<CouncilMember> = listOf(
            deepSeek(ModelProviderFactory.modelOverride?.invoke(context) ?: ModelProviderFactory.deepSeek(context)),
            gemini(GeminiVisionClient({ GroqKeyStore(context, "gemini").read() })))

        /** Pure: a failure as a short code, with no message that could carry a key or private text. */
        fun codeOf(e: Throwable): String {
            val http = Regex("HTTP (\\d{3})").find(e.message.orEmpty())?.groupValues?.get(1)
            return when {
                e is org.ecangi.agent.iaaa.spend.SpendMeter.BudgetReached -> "BUDGET"
                e is org.ecangi.agent.iaaa.DeepSeekKeyMissing || e is org.ecangi.agent.iaaa.GeminiKeyMissing -> "NO_KEY"
                http != null -> "HTTP_$http"
                e is java.io.IOException -> "NETWORK"
                else -> "FAILED"
            }
        }

        const val TIMEOUT_MS = 60_000L

        /**
         * One member's answer, cut to [limit] characters with the cut reported, never silent. The member runs outside
         * the caller's deep-thinking state (its route and counters belong to the owner's own question) and with a
         * deadline.
         */
        suspend fun answer(member: CouncilMember, question: String, limit: Int = 3000,
                           timeoutMs: Long = TIMEOUT_MS): CouncilAnswer = try {
            val reply = kotlinx.coroutines.withContext(org.ecangi.agent.iaaa.cognitive.DeepThinking()) {   // its own state
                kotlinx.coroutines.withTimeout(timeoutMs) { member.ask(question) }
            }
            val text = reply.text.trim()
            if (text.isBlank()) CouncilAnswer(member.name, null, "EMPTY")
            else CouncilAnswer(member.name, CouncilText.cut(text, limit), null, text.length > limit, text.length,
                reply.providerCut)
        } catch (c: kotlinx.coroutines.TimeoutCancellationException) {
            CouncilAnswer(member.name, null, "TIMEOUT")
        } catch (c: CancellationException) {
            throw c
        } catch (e: Throwable) {
            CouncilAnswer(member.name, null, codeOf(e))
        }
    }
}
