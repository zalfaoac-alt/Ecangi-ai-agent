package org.ecangi.agent.cleanv2

/**
 * View-only redaction. Technical receipts remain unchanged in the encrypted
 * task ledger; no auditing information is deleted from Room.
 */
object ChatPresentation {
    private val statuses = "(?:REPORTED|EXECUTED_UNVERIFIED|PARTIALLY_EXECUTED|" +
        "TOOL_FAILED|VERIFIED_LOCAL|AWAITING_APPROVAL|QUEUED|RUNNING|SUCCEEDED|FAILED|DENIED)"
    private val technicalLines = listOf(
        Regex("(?i)^\\s*(?:Execution evidence|Tool receipts?|Tool Execution Log|" +
            "Task(?:\\s+ID)?|Run ID|Job ID|Trace ID|Tool call ID)\\s*[:#=].*$"),
        Regex("(?i)^\\s*(?:state|status)\\s*[:=]\\s*" + statuses + "\\s*$"),
        Regex("(?i)^\\s*" + statuses + "\\s*$"),
        Regex("(?i)^\\s*Task\\s+[0-9a-f]{8,}(?:\\s*[•|:].*)?$"),
        Regex("""^\s*\{[^{}]*"(?:task_id|tool_call_id|execution_evidence|tool_receipts)"[^{}]*\}\s*$""")
    )

    fun isTechnicalLine(line: String): Boolean = technicalLines.any { it.matches(line.trim()) }

    /** Remove inline machine receipts too, without altering the encrypted audit ledger. */
    private val inlineReceipt = Regex(
        "(?i)(?:Execution evidence|state|status)\\s*[:=]\\s*" + statuses + "\\b")
    private val inlineId = Regex(
        "(?i)(?:Task ID|tool_call_id|job id|run id|trace id)" +
            "\\s*[:=#]\\s*[0-9a-f][0-9a-f-]{7,}")
    private val inlineToolReceipt = Regex(
        "(?i)Tool receipts?\\s*:\\s*\\d+\\s+(?:successful|completed)" +
            "[^\\n]*")

    private val thinkingBlocks = Regex("(?is)<think>.*?</think>")
    private val protocolFragments = Regex("(?m)^\\s*(?:<\\|im_start\\|>|<\\|im_end\\|>|" +
        "<\\|assistant\\|>|<\\|end\\|>).*?$")

    fun visible(raw: String): String {
        val sanitized = raw.replace(thinkingBlocks, "").replace(protocolFragments, "")
        val filtered = sanitized.lineSequence()
            .filterNot(::isTechnicalLine)
            .joinToString("\n")
            .replace(inlineReceipt, "")
            .replace(inlineId, "")
            .replace(inlineToolReceipt, "")
        return filtered.lines().map { it.trimEnd() }
            .joinToString("\n").trim()
    }
}
