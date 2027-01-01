package org.ecangi.agent.iaaa.composio

/** Pure: the linked accounts as he sees them, his own choices joined with what the provider says now. */
internal object AccountList {
    /** [state]: null = not known at this moment, so nothing is said about it. */
    data class Entry(val id: String, val rule: AccountRules.Rule, val state: String?) {
        val direct: Boolean get() = AccountRulesText.direct(id)
        val ended: Boolean get() = state == ComposioLinkState.EXPIRED || state == ComposioLinkState.REVOKED
    }

    /** Known here, and the provider's full list no longer has it. */
    const val GONE = "gone"

    /** [live]: the provider's full list, or null when it could not be read. */
    fun entries(rules: Map<String, AccountRules.Rule>, live: List<ComposioAccounts.Row>?): List<Entry> {
        val now = live?.associateBy { it.id }
        val known = rules.map { (id, rule) ->
            Entry(id, rule.copy(label = ComposioOffers.accountLabel(now?.get(id)?.label ?: rule.label, id)), when {
                AccountRulesText.direct(id) || now == null -> null
                else -> now[id]?.state ?: GONE
            })
        }
        // Linked, but never used by Eagle yet: he sees it here too, so that he can end it.
        val unmet = live.orEmpty().filter { it.id !in rules }
            .map { Entry(it.id, AccountRules.Rule(it.toolkit, it.label), it.state) }
        return known + unmet
    }
}
