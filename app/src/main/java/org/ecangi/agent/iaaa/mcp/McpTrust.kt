package org.ecangi.agent.iaaa.mcp

/** The colour of one tool and why. Colours never override the owner's red lines, they only narrow what runs unasked. */
internal object McpTrust {
    data class Assessment(val color: McpColor, val reasons: List<String>)

    /**
     * RED  = never offered: money-moving or financial writes, a failed known-answer test, a card needed.
     * GREEN = every one of: owner allowed automatic reading, the server says read-only, the known-answer test passed
     *         on this exact contract, free, no drift, not financial. A server's own claims alone are never enough.
     * YELLOW = everything else: usable only with the owner's approval of each call.
     */
    fun assess(server: McpServer, tool: ToolRecord, schemaText: String = ""): Assessment {
        val readOnly = tool.readOnlyHint == true
        val financial = McpFinancial.looksFinancial(tool.name, tool.description, schemaText)
        val red = mutableListOf<String>()
        if (financial && !readOnly) red += "FINANCIAL_WRITE"
        if (tool.fixture == FixtureResult.FAIL) red += "FIXTURE_FAILED"
        if (server.cost == McpCost.CARD_REQUIRED) red += "CARD_REQUIRED"
        if (red.isNotEmpty()) return Assessment(McpColor.RED, red)
        val yellow = mutableListOf<String>()
        if (!readOnly) yellow += "NOT_VERIFIED_READ_ONLY"
        if (financial) yellow += "FINANCIAL_READ"
        if (server.cost != McpCost.FREE) yellow += "COST_NOT_FREE"
        if (tool.fixture != FixtureResult.PASS) yellow += "NO_KNOWN_ANSWER_TEST"
        if (tool.fixture == FixtureResult.PASS && tool.verifiedHash != tool.contractHash) yellow += "CONTRACT_CHANGED"
        if (!server.ownerAutoRead) yellow += "OWNER_DID_NOT_ALLOW_AUTO_READ"
        if (server.source == McpSource.REGISTRY && !server.ownerAutoRead) yellow += "UNKNOWN_PUBLISHER"
        return Assessment(if (yellow.isEmpty()) McpColor.GREEN else McpColor.YELLOW, yellow.distinct())
    }
}

/** A second, structural layer over the owner's red line: tools that move money are not offered. */
internal object McpFinancial {
    private val TERMS = Regex(
        "(?i)\\b(payments?|pay|transfers?|wire|refunds?|charge|invoices?|checkout|purchase|buy|sell|trade|trading|" +
            "withdraw|deposit|crypto|wallet|bank|banking|paiement|virement|achat|vente|portefeuille|banque|remboursement)\\b" +
            "|دفع|تحويل|حوالة|شراء|بيع|محفظة|بنك|سحب|إيداع")

    fun looksFinancial(vararg parts: String): Boolean = parts.any { TERMS.containsMatchIn(it) }
}
