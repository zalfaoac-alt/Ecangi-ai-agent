package org.ecangi.agent.cleanv2

/** Presentation only. Technical audit evidence remains intact in the Room ledger. */
object ChatPresentation {
    private val receiptPattern = Regex(
        """\n\s*Execution evidence: (?:REPORTED|EXECUTED_UNVERIFIED|PARTIALLY_EXECUTED|TOOL_FAILED)\s*\nTool receipts:.*""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )
    private val oldToolLog = Regex(
        """\nTool Execution Log: (?:No tools invoked\.|[a-z_]+: (?:completed|unsuccessful)[^\n]*)"""
    )

    fun visible(raw: String): String =
        raw.replace(receiptPattern, "").replace(oldToolLog, "").trim()
}
