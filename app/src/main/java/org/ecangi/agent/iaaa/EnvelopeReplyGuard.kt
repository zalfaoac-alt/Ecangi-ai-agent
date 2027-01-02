package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.ecangi.agent.iaaa.cite.ChatPrompts
import org.ecangi.agent.iaaa.cite.FreeAnswer
import org.json.JSONArray
import org.json.JSONObject

/** Free text becomes the app's own form; only a broken form is asked for again, at most once. */
object EnvelopeReplyGuard {
    data class Kept(val text: String, val extraRounds: Int)

    suspend fun ensure(provider: LLMProvider, messages: JSONArray, text: String, failClosed: Boolean = false,
                       records: List<ToolExecutionRecord> = emptyList()): Kept {
        if (text.isNotBlank() && !FreeAnswer.isForm(text)) return Kept(FreeAnswer.form(text, records), 0)
        val parsed = AnswerEnvelopeParser.parse(text)
        if (parsed is AnswerEnvelopeParser.Parsed.Ok) return Kept(text, 0)
        if (!ModelGate.open()) return Kept(text, 0)   // no call is left: shown as it came
        val reason = (parsed as AnswerEnvelopeParser.Parsed.Invalid).reason
        val corrected = JSONArray(messages.toString())
            .put(JSONObject().put("role", "assistant").put("content", text))
            .put(JSONObject().put("role", "user").put("content", ChatPrompts.formatRetry(reason)))
        val revision = try {
            provider.ask(corrected)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (failClosed) throw e
            return Kept(text, 1)
        }
        val revised = when {
            revision.finishReason == "length" -> AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER
            revision.toolCalls.isNotEmpty() -> text
            else -> revision.content?.trim().orEmpty().ifEmpty { text }.let { FreeAnswer.form(it, records) }
        }
        return Kept(revised, 1)
    }

    /** An answer as the model wrote it, with what the tools returned for it. */
    class Draft(val text: String, val failClosed: Boolean = false,
                val records: List<ToolExecutionRecord> = emptyList())

    /** Shared finalization: repair the envelope, then allow one language correction and repair. */
    suspend fun finalize(provider: LLMProvider, messages: JSONArray, question: String, draft: Draft): Kept {
        val text = draft.text
        val failClosed = draft.failClosed
        val records = draft.records
        if (text == AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER) return Kept(text, 0)
        val kept = ensure(provider, messages, text, failClosed, records)
        val parsed = AnswerEnvelopeParser.parse(kept.text) as? AnswerEnvelopeParser.Parsed.Ok
            ?: return kept
        val declared = runCatching { JSONObject(kept.text.trim().removePrefix("```json").removePrefix("```")
            .removeSuffix("```").trim()).optString("language") }
            .getOrNull()?.takeIf { it.isNotBlank() }
        val instruction = AnswerLanguage.correctionFor(declared, parsed.envelope.answer, question) ?: return kept
        if (!ModelGate.open()) return kept
        val corrected = JSONArray(messages.toString())
            .put(JSONObject().put("role", "assistant").put("content", kept.text))
            .put(JSONObject().put("role", "user").put("content", instruction))
        val reply = try { provider.ask(corrected) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (failClosed) throw e else null }
        if (reply == null || reply.finishReason == "length" || reply.toolCalls.isNotEmpty())
            return Kept(kept.text, kept.extraRounds + 1)
        val repaired = ensure(provider, corrected, reply.content?.trim().orEmpty(), failClosed, records)
        val candidate = AnswerEnvelopeParser.parse(repaired.text) as? AnswerEnvelopeParser.Parsed.Ok
        val accepted = candidate != null && candidate.envelope.mode == parsed.envelope.mode &&
            candidate.envelope.citations == parsed.envelope.citations &&
            AnswerEnvelopeParser.actionClaims(repaired.text) == AnswerEnvelopeParser.actionClaims(kept.text) &&
            AnswerLanguage.correctionFor(declared, candidate.envelope.answer, question) == null
        return Kept(if (accepted) repaired.text else kept.text, kept.extraRounds + 1 + repaired.extraRounds)
    }
}
