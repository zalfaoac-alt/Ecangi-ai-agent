package org.ecangi.agent.iaaa.promises

import android.content.Context
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.ecangi.agent.iaaa.provider.BackupMind
import org.ecangi.agent.iaaa.provider.BudgetHandover
import org.ecangi.agent.iaaa.provider.FreeProviderPolicy
import org.ecangi.agent.iaaa.provider.ProviderMode
import org.ecangi.agent.iaaa.provider.ServiceTold
import org.ecangi.agent.iaaa.spend.SpendMeter

/** Whether a source of the commitments may be read by a model now, by the owner's phone-only mode and budget. */
internal class CommitmentBudget(private val context: Context, private val told: ServiceTold) {
    /** His budget when it was last too small for a question, though some of it was left. */
    private var tooSmall: SpendMeter.Status? = null
    private fun paid() = CommitmentAndroidPorts.account(BackupMind.main(context) != null)
    private fun status() = SpendMeter.Store(context).status(paid())

    fun full() { tooSmall = status() }

    /** No question goes to his approved service now, and a free one he allowed can answer about his own words. */
    fun ownWordsOnly(): Boolean {
        val now = status()
        val spent = now.closed || now == tooSmall || FreeProviderPolicy(context).mode == ProviderMode.FREE_ONLY
        return spent && !StrictLocal.on() && BudgetHandover.freeReady(context)
    }

    /**
     * Null: it may. Mail and files are read by the service he approved only; at its budget they wait, and he is told
     * why. His [chats] may go on with a free service he allowed for them.
     */
    fun waiting(chats: Boolean = false): SourceOutcome? {
        val blocked = CommitmentAndroidPorts.refusal(StrictLocal.on(), status().closed)
        val money = blocked == SourceOutcome.NO_BUDGET
        return if (money && chats && BudgetHandover.freeReady(context)) null
        else blocked.also { if (money) told.stopped(SpendMeter.BudgetReached(paid(), ""), chats) }
    }
}
