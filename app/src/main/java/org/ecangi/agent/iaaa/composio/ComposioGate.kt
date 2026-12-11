package org.ecangi.agent.iaaa.composio

import org.json.JSONObject

/** Uses Composio's structured catalog categories and tags, not the owner/model's wording. */
internal object ComposioGate {
    enum class Tier(val canRemember: Boolean) { READ_ONLY(true), CONFIRM(true), STRICT(false), HUMAN_ONLY(false) }
    private val finance = setOf("payments", "payment-processing", "finance", "banking", "billing", "invoicing",
        "proposal-invoice-management", "accounting", "commerce", "ecommerce", "shopping-checkout",
        "trading", "crypto", "cryptocurrency", "gambling", "betting", "securities")
    private val humanOnly = setOf("trading", "gambling", "betting", "securities")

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
        val read = "readOnlyHint" in values && values.none { it in setOf("createHint", "updateHint", "destructiveHint") }
        return when {
            categories.isEmpty() || showsChargeWarning(tool, categories) -> Tier.STRICT
            read -> Tier.READ_ONLY
            instant?.opt("supported") == false -> Tier.CONFIRM
            else -> Tier.STRICT
        }
    }

    fun voiceYes(transcript: String?) = transcript?.trim() == "نعم"

    fun chooseAccount(accounts: List<String>, selected: String?): String? =
        if (selected == null) accounts.singleOrNull() else accounts.singleOrNull { it == selected }
}
