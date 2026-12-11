package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.json.JSONArray
import org.json.JSONObject

/** The orchestrator's ending when its tool budget is used up (moved out of IAAACore to keep it under 300 lines). */
internal object CoreEndings {
    suspend fun atLimit(provider: LLMProvider, permissions: Map<String, ToolPermission>, messages: JSONArray,
                        observations: List<ToolExecutionRecord>, rounds: Int, reason: String, prompt: String,
                        requiredSatisfied: Boolean): AgentAnswer {
        if (prompt.startsWith("User question: ")) return ProviderFailure.answer(prompt, rounds, ProviderFailure.Kind.INCOMPLETE)
        val finalMessages = JSONArray(messages.toString()).put(JSONObject().put("role", "user")
            .put("content", ToolLimitEnding.FINAL_INSTRUCTION))
        val reply = try { provider.complete(finalMessages, JSONArray(), "none") }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (e is ProviderFailure.Unavailable) throw e; null }
        val text = reply?.content?.trim().orEmpty()
        if (requiredSatisfied && reply != null && reply.finishReason != "length" &&
            reply.toolCalls.isEmpty() && text.isNotEmpty()) {
            val kept = try {
                val repaired = EnvelopeReplyGuard.finalize(provider, finalMessages, ActionPolicy.userQuestion(prompt), text, failClosed = true)
                AgentAnswer(repaired.text, observations.toList(), rounds + 1 + repaired.extraRounds)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                return ToolLimitEnding.partialAnswer(observations, rounds + 2, reason, permissions,
                    ToolLimitEnding.languageOf(ActionPolicy.userQuestion(prompt)))
            }
            if (AnswerEnvelopeParser.parse(kept.text) is AnswerEnvelopeParser.Parsed.Ok) return kept
            return ToolLimitEnding.partialAnswer(observations, kept.modelRounds, reason, permissions,
                ToolLimitEnding.languageOf(ActionPolicy.userQuestion(prompt)))
        }
        return ToolLimitEnding.partialAnswer(observations, rounds + 1, reason, permissions,
            ToolLimitEnding.languageOf(ActionPolicy.userQuestion(prompt)))
    }
}
