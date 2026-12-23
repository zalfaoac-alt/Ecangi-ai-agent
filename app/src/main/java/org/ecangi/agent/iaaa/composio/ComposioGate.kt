package org.ecangi.agent.iaaa.composio

import org.json.JSONObject

/** Uses Composio's structured catalog categories and tags, not the owner/model's wording. */
internal object ComposioGate {
    enum class Tier(val canRemember: Boolean) { READ_ONLY(true), CONFIRM(true), STRICT(false), HUMAN_ONLY(false) }
    private val finance = setOf("payments", "payment-processing", "finance", "banking", "billing", "invoicing",
        "proposal-invoice-management", "accounting", "commerce", "ecommerce", "shopping-checkout",
        "trading", "crypto", "cryptocurrency", "gambling", "betting", "securities")
    private val humanOnly = setOf("trading", "gambling", "betting", "securities")
    /** Words of a tool's own identifier that move money or commit to a purchase, whatever app it belongs to. */
    private val moneyWords = setOf("PAY", "PAYMENT", "PAYMENTS", "PAYOUT", "PAYOUTS", "CHARGE", "CHARGES", "REFUND",
        "REFUNDS", "CHECKOUT", "PURCHASE", "PURCHASES", "BUY", "SELL", "WITHDRAW", "WITHDRAWAL", "DEPOSIT", "DONATE")
    /** In a money app these change something even when its catalog entry says "read". */
    private val actionWords = setOf("CREATE", "SEND", "PAY", "CHARGE", "CAPTURE", "CONFIRM", "EXECUTE", "TRANSFER",
        "REFUND", "UPDATE", "DELETE", "CANCEL", "PLACE", "SUBMIT", "BUY", "SELL", "WITHDRAW", "DEPOSIT", "APPROVE")

    private val readWords = setOf("LIST", "GET", "SEARCH", "FETCH", "FIND", "RETRIEVE")

    /** The tool's own identifier says it moves money; "list payments" only looks at them. */
    private fun movesMoney(slug: String): Boolean = words(slug).let { all ->
        all.any { it in moneyWords } && (all.none { it in readWords } || all.any { it in actionWords })
    }

    private fun words(slug: String): Set<String> = slug.uppercase(java.util.Locale.ROOT).split('_', '-').toSet()

    fun showsChargeWarning(tool: JSONObject, categories: Set<String>): Boolean {
        val instant = tool.optJSONObject("instant")
        return categories.any { it in finance } || tool.has("price") || tool.has("instant_charge") ||
            instant?.let { it.has("price") || it.has("instant_charge") } == true
    }

    fun tier(tool: JSONObject, categories: Set<String>): Tier {
        if (categories.any { it in humanOnly }) return Tier.HUMAN_ONLY
        val instant = tool.optJSONObject("instant")
        val tags = tool.optJSONArray("tags")
        val values = (0 until (tags?.length() ?: 0)).mapNotNull { tags?.opt(it) as? String }.toSet()
        val read = "readOnlyHint" in values && values.none { it in setOf("createHint", "updateHint",
            "destructiveHint") }
        // Owner's red line: Eagle never pays, sells, transfers or orders. In a money app it may only read, and he
        // approves each read; anything that changes something there is left to him.
        val money = categories.any { it in finance }
        val reads = read && words(tool.optString("slug")).none { it in actionWords }
        return when {
            money && !reads -> Tier.HUMAN_ONLY
            categories.isEmpty() || showsChargeWarning(tool, categories) -> Tier.STRICT
            read -> Tier.READ_ONLY
            instant?.opt("supported") == false -> Tier.CONFIRM
            else -> Tier.STRICT
        }
    }

    /** Catalog metadata cannot downgrade a mail mutation into an unapproved read.
     * The exact read operation identifiers are a protocol contract, not natural-language routing.
     */
    fun effectiveTier(toolkit: String, slug: String, catalog: Tier): Tier = when {
        catalog == Tier.HUMAN_ONLY -> catalog
        catalog != Tier.READ_ONLY && movesMoney(slug) -> Tier.HUMAN_ONLY
        toolkit.equals("github", true) && catalog != Tier.READ_ONLY -> Tier.HUMAN_ONLY
        toolkit.equals("gmail", true) && slug !in setOf(GmailReadSummary.SLUG, GmailReadSummary.MESSAGE_SLUG,
            GmailReadSummary.THREAD_SLUG) -> Tier.STRICT
        else -> catalog
    }


    fun chooseAccount(accounts: List<String>, selected: String?): String? =
        if (selected == null) accounts.singleOrNull() else accounts.singleOrNull { it == selected }
}
