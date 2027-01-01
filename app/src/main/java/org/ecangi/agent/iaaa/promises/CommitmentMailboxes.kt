package org.ecangi.agent.iaaa.promises

import android.content.Context
import org.ecangi.agent.cleanv2.ConnectorSelection
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.composio.AccountRules
import org.ecangi.agent.iaaa.composio.AccountRulesText

/** The linked mailboxes the engine may read alone, through the same read-only scan as the owner's own tap. */
internal class CommitmentMailboxes(
    private val context: Context, private val lease: PromisePublication.Lease
) {
    /** Nobody is there to answer: anything that would ask the owner is refused at once, never assumed. */
    private class Unattended : SessionToolApproval() {
        override suspend fun confirmConnector(
            app: String, preview: String, accounts: List<Pair<String, String>>, strict: Boolean, allowRemember: Boolean
        ): ConnectorSelection? = null
    }

    fun accounts(): List<String?> = readable(AccountRules.all())
    fun standby(): List<String?> = standby(AccountRules.all())

    suspend fun scan(sweep: PromiseSweep): CommitmentMail.Found {
        var next: PromiseScan.Continuation? = null
        var account: String? = null
        var added = 0
        var partial = false
        var pages = 0
        do {
            val result = PromiseScan.run(context, Unattended(), lease, next, PromiseScan.Inputs.forApp(context, sweep))
            next = result.continuation
            account = result.sourceAccount ?: account
            added += result.added
            partial = partial || result.partial && next == null
        } while (next != null && ++pages < PAGES)
        return CommitmentMail.Found(account, added, next == null, partial)
    }

    companion object {
        private const val PAGES = 5

        /** Personal mailboxes he left on. A work mailbox needs his approval each time, so it is not read here. */
        fun readable(rules: Map<String, AccountRules.Rule>): List<String?> {
            val known = rules.filterValues { it.toolkit.equals("gmail", ignoreCase = true) }
            val (direct, linked) = free(known).partition(AccountRulesText::direct)
            return if (known.isEmpty()) listOf(null) else linked.ifEmpty { direct }
        }

        /** The direct route serves Gmail while Composio cannot, and only then; alone it is an ordinary mailbox. */
        fun standby(rules: Map<String, AccountRules.Rule>): List<String?> =
            free(rules.filterValues { it.toolkit.equals("gmail", ignoreCase = true) })
                .filter(AccountRulesText::direct) - readable(rules).toSet()

        private fun free(known: Map<String, AccountRules.Rule>): List<String> =
            known.filterValues { !it.excluded && it.kind == AccountRules.Kind.PERSONAL }.keys.toList()
    }
}
