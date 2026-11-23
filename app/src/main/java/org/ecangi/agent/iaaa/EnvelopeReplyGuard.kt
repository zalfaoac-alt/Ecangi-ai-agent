package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.ecangi.agent.iaaa.cite.ChatPrompts
import org.json.JSONArray
import org.json.JSONObject

/** Chat replies must be the {mode,answer,citations} envelope: at most one corrective call, never more. */
object EnvelopeReplyGuard {
    data class Kept(val text: String, val extraRounds: Int)

    suspend fun ensure(provider: LLMProvider, messages: JSONArray, text: String): Kept {
        val parsed = AnswerEnvelopeParser.parse(text)
        if (parsed is AnswerEnvelopeParser.Parsed.Ok) return Kept(text, 0)
        val reason = (parsed as AnswerEnvelopeParser.Parsed.Invalid).reason
        val corrected = JSONArray(messages.toString())
            .put(JSONObject().put("role", "assistant").put("content", text))
            .put(JSONObject().put("role", "user").put("content", ChatPrompts.formatRetry(reason)))
        val revision = try {
            provider.complete(corrected, JSONArray(), "none")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return Kept(text, 1)
        }
        val revised = when {
            revision.finishReason == "length" -> AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER
            revision.toolCalls.isNotEmpty() -> text
            else -> revision.content?.trim().orEmpty().ifEmpty { text }
        }
        return Kept(revised, 1)
    }
}
