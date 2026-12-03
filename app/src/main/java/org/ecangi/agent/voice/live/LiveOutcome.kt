package org.ecangi.agent.voice.live

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.execution.StepVerifier

/**
 * One authoritative decision for whether a voice task succeeded. Used by both the owner-task path and
 * the public-research path, so no path can report a failed outcome as completed.
 */
internal object LiveOutcome {
    /** A tool step counts as success only when the verifier agrees, not when execute() merely returned. */
    fun verifiedSuccess(record: ToolExecutionRecord): Boolean =
        record.success && StepVerifier.succeeded(StepVerifier.verify(record.name, true, record.output))

    /**
     * Failed when the provider gave no answer, the answer was cut off, or tools ran but none was verified.
     * A recovered or optional failure next to a verified step is not a task failure.
     */
    fun failed(answer: AgentAnswer, prompt: String): Boolean {
        if (answer.text == AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER) return true
        if (ProviderFailure.isFailure(answer, prompt)) return true
        val steps = answer.toolResults
        // A write he asked for that failed or stayed unproven fails the answer; a write he declined does not (audit).
        if (steps.any { ExecutionPolicy.consequential(it.name) && !declined(it) && !verifiedSuccess(it) }) return true
        return steps.isNotEmpty() && steps.none { verifiedSuccess(it) }
    }

    private fun declined(record: ToolExecutionRecord): Boolean = record.output.contains("APPROVAL_REQUIRED_OR_DENIED")

}
