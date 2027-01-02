package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.json.JSONArray
import org.json.JSONObject

/** The orchestrator's ending when its tool budget is used up (moved out of IAAACore to keep it under 300 lines). */
internal object CoreEndings {
    /** The execution-outcome guard over the actions of this run; a locally summarised connector answer is final. */
    fun guarded(result: AgentAnswer, observations: List<ToolExecutionRecord>, question: String, envelopeMode: Boolean,
                permissionFor: (String) -> ToolPermission): AgentAnswer {
        val actions = observations.filter { it.actionVerdict != null ||
            ExecutionOutcomeGuard.isAction(it.name, permissionFor(it.name)) }
        return if (result.toolResults.any { it.localConnectorSummary != null } ||
            nativeResearchReceipt(actions, result)) result
        else ExecutionOutcomeGuard.apply(result, actions, observations, question, envelopeMode)
    }

    private fun nativeResearchReceipt(actions: List<ToolExecutionRecord>, answer: AgentAnswer): Boolean =
        actions.singleOrNull()?.let {
            it.name == "background_research" && it.id.startsWith("native-research:") &&
                it.actionReportRendered && it in answer.toolResults
        } == true

    /** True when the tool refused for a policy reason (not a failure of the tool itself). */
    fun refused(output: String): Boolean = output in setOf("FORBIDDEN", "UNKNOWN_TOOL", "MODULE_DISABLED",
        "APPROVAL_REQUIRED_OR_DENIED", "DENIED_BY_OWNER", "FINANCIAL_ACTIONS_DISABLED", "APPROVAL_PREVIEW_TOO_LARGE",
        "OWNER_ABSOLUTE_BAN", org.ecangi.agent.iaaa.waiting.WaitingActions.CODE,
        ActionPolicy.URL_NOT_ALLOWED) || org.ecangi.agent.iaaa.governance.ActionGate.isRefusal(output)

    suspend fun language(provider: LLMProvider, messages: JSONArray, prompt: String, text: String,
                         observations: List<ToolExecutionRecord>, rounds: Int): AgentAnswer {
        val kept = try { EnvelopeReplyGuard.finalize(provider, messages, ActionPolicy.userQuestion(prompt),
            EnvelopeReplyGuard.Draft(text, failClosed = true, records = observations)) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (ProviderFailure.ends(e)) throw e
                return ProviderFailure.answer(prompt, rounds + 1, observations = observations)
            }
        return AgentAnswer(kept.text, observations.toList(), rounds + kept.extraRounds)
    }

    suspend fun atLimit(provider: LLMProvider, permissions: Map<String, ToolPermission>, messages: JSONArray,
                        observations: List<ToolExecutionRecord>, rounds: Int, reason: String, prompt: String,
                        requiredSatisfied: Boolean): AgentAnswer {
        if (prompt.startsWith("User question: ")) return ProviderFailure.answer(
            prompt, rounds, ProviderFailure.Kind.INCOMPLETE)
        val finalMessages = JSONArray(messages.toString()).put(JSONObject().put("role", "user")
            .put("content", ToolLimitEnding.FINAL_INSTRUCTION))
        val reply = try { provider.ask(finalMessages) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (ProviderFailure.ends(e)) throw e
                null
            }
        val text = reply?.content?.trim().orEmpty()
        if (requiredSatisfied && reply != null && reply.finishReason != "length" &&
            reply.toolCalls.isEmpty() && text.isNotEmpty()) {
            val kept = try {
                val repaired = EnvelopeReplyGuard.finalize(provider, finalMessages, ActionPolicy.userQuestion(prompt),
                    EnvelopeReplyGuard.Draft(text, failClosed = true, records = observations))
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
