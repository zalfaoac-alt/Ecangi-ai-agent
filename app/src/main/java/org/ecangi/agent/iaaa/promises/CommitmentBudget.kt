package org.ecangi.agent.iaaa.promises

import android.content.Context
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.ecangi.agent.iaaa.provider.BackupMind
import org.ecangi.agent.iaaa.provider.BudgetHandover
import org.ecangi.agent.iaaa.provider.ServiceTold
import org.ecangi.agent.iaaa.spend.SpendMeter

/** Whether a source of the commitments may be read by a model now, by the owner's phone-only mode and budget. */
internal class CommitmentBudget(private val context: Context, private val told: ServiceTold) {
    /**
     * Null: it may. Mail and files are read by the service he approved only; at its budget they wait, and he is told
     * why. His [chats] may go on with a free service he allowed for them.
     */
    fun waiting(chats: Boolean = false): SourceOutcome? {
        val paid = CommitmentAndroidPorts.account(BackupMind.main(context) != null)
        val blocked = CommitmentAndroidPorts.refusal(StrictLocal.on(), SpendMeter.Store(context).status(paid).closed)
        val money = blocked == SourceOutcome.NO_BUDGET
        return if (money && chats && BudgetHandover.freeReady(context)) null
        else blocked.also { if (money) told.stopped(SpendMeter.BudgetReached(paid, ""), chats) }
    }
}
