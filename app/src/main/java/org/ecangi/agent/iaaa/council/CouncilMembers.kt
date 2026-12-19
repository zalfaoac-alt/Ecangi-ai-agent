package org.ecangi.agent.iaaa.council

import android.content.Context
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.cleanv2.FilePickerHelper
import org.ecangi.agent.cleanv2.GeminiVisionClient
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.json.JSONArray
import org.json.JSONObject

/** One model the council can ask. [ask] gets only the cleaned question; it has no tools and no memory. */
internal class CouncilMember(val name: String, val ask: suspend (String) -> String) {
    companion object {
        const val SYSTEM = "You are one member of a panel of independent models. Answer the question directly and briefly. " +
            "Say plainly when you are unsure. You have no tools, no web access and no memory of the asker."

        fun messages(question: String): JSONArray = JSONArray()
            .put(JSONObject().put("role", "system").put("content", SYSTEM))
            .put(JSONObject().put("role", "user").put("content", question))

        fun geminiBody(question: String): String = JSONObject()
            .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", question))))).toString()

        fun deepSeek(provider: LLMProvider) = CouncilMember("DeepSeek") { q ->
            // The factory's provider falls back to Gemini on failure; the council needs DeepSeek's own voice.
            val own = (provider as? GeminiFallbackProvider)?.primary ?: provider
            own.complete(messages(q), JSONArray(), "none").content.orEmpty()
        }

        fun gemini(client: GeminiVisionClient) = CouncilMember("Gemini") { q ->
            FilePickerHelper.visionTextFromResponse(client.generate(geminiBody(q)))
        }

        fun production(context: Context): List<CouncilMember> = listOf(
            deepSeek(ModelProviderFactory.create(context)),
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

        suspend fun answer(member: CouncilMember, question: String): CouncilAnswer = try {
            val text = member.ask(question).trim()
            if (text.isBlank()) CouncilAnswer(member.name, null, "EMPTY") else CouncilAnswer(member.name, text.take(4000), null)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Throwable) {
            CouncilAnswer(member.name, null, codeOf(e))
        }
    }
}
