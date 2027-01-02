package org.ecangi.agent.iaaa.mcp

import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.ecangi.agent.iaaa.deepmemory.BackupSecretValues
import org.json.JSONArray
import org.json.JSONObject

/** The colour of one tool and why. Colours never override the owner's red lines, they only narrow what runs unasked. */
internal object McpTrust {
    data class Assessment(val color: McpColor, val reasons: List<String>)

    const val EVIDENCE_MS = 7L * 24 * 60 * 60 * 1000
    const val CLOCK_SKEW_MS = 5L * 60 * 1000

    /**
     * RED  = never offered: contradictory claims, a failed known-answer test, a card needed.
     * GREEN = every one of: the owner allowed automatic reading, the server says read-only and not destructive, the
     *         known-answer test passed on this exact contract in the last 7 days, free, not financial.
     * YELLOW = everything else, money and declared destruction among them (his rule of 1 Jan 2027): usable only with
     * the
     *          owner's approval of each call, on a card that says what it may do.
     * Only the server's claims that NARROW what runs are believed without a test; a claim that widens it never is.
     * [now] 0 means "do not check the age of the test" (only for callers that have no clock).
     */
    fun assess(server: McpServer, tool: ToolRecord, now: Long = 0): Assessment {
        val readOnly = tool.readOnlyHint == true
        val destructive = tool.destructiveHint == true
        val financial = McpFinancial.looksFinancial(tool.name, tool.description, server.name, McpFinancial.hostOf(
            server.url), tool.inputNames)
        val red = mutableListOf<String>()
        if (readOnly && destructive) red += "CONTRADICTORY_CLAIMS"
        if (tool.fixture == FixtureResult.FAIL) red += "FIXTURE_FAILED"
        if (server.cost == McpCost.CARD_REQUIRED) red += "CARD_REQUIRED"
        if (red.isNotEmpty()) return Assessment(McpColor.RED, red.distinct())
        val yellow = mutableListOf<String>()
        if (!readOnly) yellow += "NOT_VERIFIED_READ_ONLY"
        if (destructive) yellow += "DECLARED_DESTRUCTIVE"
        if (financial) yellow += if (readOnly) "FINANCIAL_READ" else "FINANCIAL_WRITE"
        if (server.cost != McpCost.FREE) yellow += "COST_NOT_FREE"
        if (tool.fixture != FixtureResult.PASS) yellow += "NO_KNOWN_ANSWER_TEST"
        if (tool.fixture == FixtureResult.PASS && tool.verifiedHash != tool.contractHash) yellow += "CONTRACT_CHANGED"
        if (tool.fixture == FixtureResult.PASS && now > 0 &&
            now - tool.fixtureAt > EVIDENCE_MS) yellow += "TEST_EXPIRED"
        // A clock that moved backwards must not make an old or invented test look fresh.
        if (tool.fixture == FixtureResult.PASS && now > 0 &&
            tool.fixtureAt - now > CLOCK_SKEW_MS) yellow += "TEST_TIME_IN_FUTURE"
        // The last look at the server failed: what was recorded may no longer be true, so nothing runs unasked.
        if (server.lastError != null) yellow += "LAST_CHECK_FAILED"
        if (!server.ownerAutoRead) yellow += "OWNER_DID_NOT_ALLOW_AUTO_READ"
        if ((server.source == McpSource.REGISTRY || server.source == McpSource.MODEL) &&
            !server.ownerAutoRead) yellow += "UNKNOWN_PUBLISHER"
        return Assessment(if (yellow.isEmpty()) McpColor.GREEN else McpColor.YELLOW, yellow.distinct())
    }
}

/**
 * A second, structural layer over the owner's red line. It can only NARROW (refuse or demote); it never grants trust,
 * so a server that words things innocently gains nothing from it and loses nothing from it either: what makes a tool
 * green is the test, and what protects money is that no write runs without the owner approving that exact call.
 */
internal object McpFinancial {
    private val TERMS = Regex(
        "(?i)(?<![a-z])(payments?|pay|payout|transfers?|wire|refunds?|charge|invoices?|checkout|purchase|buy|sell|trade|trading|" +
            "withdraw|deposit|crypto|wallet|bank|banking|iban|swift|card|amount|currency|paiement|virement|achat|vente|" +
            "portefeuille|banque|remboursement)(?![a-z])|دفع|تحويل|حوالة|شراء|بيع|محفظة|بنك|سحب|إيداع|بطاقة|مبلغ")

    fun looksFinancial(vararg parts: String): Boolean = parts.any { TERMS.containsMatchIn(it) }

    fun hostOf(url: String): String = runCatching { java.net.URI(url).host.orEmpty() }.getOrDefault("")

    /**
     * The call's own arguments: a financial word in any key or value, or a card or account number. Such a call is no
     * harmless test.
     */
    fun argumentsLookFinancial(arguments: JSONObject): Boolean {
        val text = StringBuilder()
        fun walk(v: Any?) {
            when (v) {
                is JSONObject -> v.keys().forEach { text.append(it).append(' '); walk(v.opt(it)) }
                is JSONArray -> (0 until v.length()).forEach { walk(v.opt(it)) }
                is String -> text.append(v).append(' ')
                is Number -> text.append(v.toString()).append(' ')
                else -> Unit
            }
        }
        walk(arguments)
        val all = text.toString()
        return looksFinancial(all) || SecretFilter.mask(all) != all
    }

    /** A read-only label never grants permission to export keys or unredacted sensitive values. */
    fun privateInput(arguments: JSONObject): Boolean {
        val raw = arguments.toString()
        return SecretFilter.isSecret(raw) || BackupSecretValues.withoutCredentials(raw) != raw
    }
}
