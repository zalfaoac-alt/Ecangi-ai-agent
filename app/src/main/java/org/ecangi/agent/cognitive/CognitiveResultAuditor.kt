package org.ecangi.agent.cognitive

import org.ecangi.agent.iaaa.AgentAnswer

/**
 * A generated answer is not an executed task; a tool receipt is not an independently
 * verified real-world outcome. Status names deliberately avoid false completion claims.
 */
enum class CognitiveOutcome {
    REPORTED, EXECUTED_UNVERIFIED, PARTIALLY_EXECUTED, TOOL_FAILED
}
data class CognitiveReceiptSummary(
    val outcome: CognitiveOutcome,
    val successfulCalls: Int,
    val failedCalls: Int,
    val toolNames: List<String>
)
object CognitiveResultAuditor {
    fun assess(answer: AgentAnswer): CognitiveReceiptSummary {
        val successful = answer.toolResults.count { it.success }
        val failed = answer.toolResults.size - successful
        val state = when {
            successful == 0 && failed == 0 -> CognitiveOutcome.REPORTED
            successful == 0 -> CognitiveOutcome.TOOL_FAILED
            failed > 0 -> CognitiveOutcome.PARTIALLY_EXECUTED
            else -> CognitiveOutcome.EXECUTED_UNVERIFIED
        }
        return CognitiveReceiptSummary(state, successful, failed,
            answer.toolResults.map { it.name }.distinct().take(20))
    }

    fun report(answer: AgentAnswer): String {
        val checked = assess(answer)
        return buildString {
            appendLine(answer.text)
            appendLine()
            append("Execution evidence: ").appendLine(checked.outcome.name)
            append("Tool receipts: ").append(checked.successfulCalls)
                .append(" successful, ").append(checked.failedCalls).appendLine(" unsuccessful.")
            if (checked.outcome == CognitiveOutcome.EXECUTED_UNVERIFIED ||
                checked.outcome == CognitiveOutcome.PARTIALLY_EXECUTED) {
                appendLine("External outcome verification: NOT PERFORMED. Tool return values are not proof of end-to-end completion.")
            }
        }
    }
}
