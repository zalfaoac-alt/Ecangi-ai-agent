package org.ecangi.agent.iaaa.composio

import org.json.JSONObject

/** Uses Composio's structured catalog categories and tags, not the owner/model's wording. */
internal object ComposioGate {
    enum class Tier(val canRemember: Boolean) { READ_ONLY(true), CONFIRM(true), STRICT(false), MONEY(false) }
    private val finance = setOf("payments", "payment-processing", "finance", "banking", "billing", "invoicing",
        "proposal-invoice-management", "accounting", "commerce", "ecommerce", "shopping-checkout",
        "trading", "crypto", "cryptocurrency", "gambling", "betting", "securities")
    /** Mail apps Composio can link besides Gmail; their changes are as irreversible as Gmail's. */
    internal val MAIL_TOOLKITS = setOf("outlook", "office365", "microsoft_outlook", "yahoo", "yahoo_mail", "zoho_mail",
        "fastmail", "proton_mail", "icloud_mail", "imap")
    private val moneyOnly = setOf("trading", "gambling", "betting", "securities")

    fun showsChargeWarning(tool: JSONObject, categories: Set<String>): Boolean {
        val instant = tool.optJSONObject("instant")
        return categories.any { it in finance } || tool.has("price") || tool.has("instant_charge") ||
            instant?.let { it.has("price") || it.has("instant_charge") } == true
    }

    fun tier(tool: JSONObject, categories: Set<String>): Tier {
        if (categories.any { it in moneyOnly }) return Tier.MONEY
        val instant = tool.optJSONObject("instant")
        val tags = tool.optJSONArray("tags")
        val values = (0 until (tags?.length() ?: 0)).mapNotNull { tags?.opt(it) as? String }.toSet()
        val read = "readOnlyHint" in values && values.none { it in setOf("createHint", "updateHint",
            "destructiveHint") }
        // Owner's rule (1 Jan 2027, replaces the earlier "never"): what touches his money runs only with his direct
        // permission, asked each time on a card that says so, never remembered and never without him.
        val app = if (categories.isEmpty()) null else categories.any { it in finance }
        return ComposioMoney.tier(tool, read, app) ?: when {
            categories.isEmpty() || showsChargeWarning(tool, categories) -> Tier.STRICT
            read -> Tier.READ_ONLY
            instant?.opt("supported") == false -> Tier.CONFIRM
            else -> Tier.STRICT
        }
    }

    /**
     * A catalog label alone cannot turn a change into an unapproved read: in GitHub and in every mail app the operation
     * must also be one [ReadContract] knows to read. The identifiers are a protocol contract, not natural language.
     */
    fun effectiveTier(toolkit: String, slug: String, catalog: Tier): Tier = when {
        catalog == Tier.MONEY -> catalog
        ComposioMoney.moves(slug, taggedRead = catalog == Tier.READ_ONLY) -> Tier.MONEY
        toolkit.equals("github", true) && (catalog != Tier.READ_ONLY || !ReadContract.holds(toolkit, slug)) ->
            Tier.STRICT
        toolkit.equals("googledrive", true) && !ReadContract.holds(toolkit, slug) -> Tier.STRICT
        // Any mail app: a send, reply, delete or move is irreversible, so it asks every time and is never remembered.
        isMail(toolkit) && !ReadContract.holds(toolkit, slug) -> Tier.STRICT
        toolkit.lowercase() in MAIL_TOOLKITS && catalog != Tier.READ_ONLY -> Tier.STRICT
        else -> catalog
    }


    /** Gmail and every other mail app: reading a mailbox is private, so the first read asks once. */
    fun isMail(toolkit: String) = toolkit.equals("gmail", true) || toolkit.lowercase() in MAIL_TOOLKITS

    /** What he must see before it happens, each time. */
    fun asksEachTime(tier: Tier) = tier == Tier.STRICT || tier == Tier.MONEY

    /** True when a read needs no approval of its own (a mailbox read always has one, then is remembered). */
    fun readsFreely(review: ComposioClient.Reviewed) = review.tier == Tier.READ_ONLY && !isMail(review.toolkit)

    /** One approval covers every read of the same mailbox, whichever read operation is used. */
    fun grantSlug(review: ComposioClient.Reviewed) =
        if (review.tier == Tier.READ_ONLY && isMail(review.toolkit)) "MAIL_READ" else review.slug

    fun chooseAccount(accounts: List<String>, selected: String?): String? =
        if (selected == null) accounts.singleOrNull() else accounts.singleOrNull { it == selected }
}
