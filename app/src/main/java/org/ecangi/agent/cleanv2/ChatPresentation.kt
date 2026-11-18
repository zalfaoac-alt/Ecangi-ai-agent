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

    fun visible(raw: String): String {
        val clean = raw.lineSequence().filterNot(::isTechnicalLine).joinToString("\n")
        return clean.trim()
    }
}
