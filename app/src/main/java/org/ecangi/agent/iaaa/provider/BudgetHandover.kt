package org.ecangi.agent.iaaa.provider

import android.content.Context
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray

/**
 * Work that is no chat answer (a night step, the commitments in his chats, insight) at the owner's budget, by his rule
 * of 31 December 2026: inside it his approved paid service works; at its end, or while he has set none, he is told and
 * a free service he consented to finishes the work. If he cannot be told, or no free service can finish it, it waits
 * and says so. Nothing else takes over: another failure stays a failure. [allowed] is asked before each request, so
 * Stop holds here too.
 */
internal class BudgetHandover(private val paid: LLMProvider, private val free: PaidFirstRoute?,
                              private val told: ServiceTold, private val freeOnly: () -> Boolean,
                              private val allowed: () -> Unit = {}) : LLMProvider {
    /** The free service that took the work over, if one did. */
    val answeredBy: String? get() = free?.selectedName

    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
        allowed()
        val tookOver = free?.selectedName != null
        val instead = when {
            tookOver -> free?.attempt(messages, tools, toolChoice)
            freeOnly() -> free?.takeOver(messages, tools, toolChoice, outage = false)
            else -> null
        }
        return try {
            // Under "free only" the paid service refuses by itself, with the words he knows.
            instead ?: paid.complete(messages, tools, toolChoice)
        } catch (reached: SpendMeter.BudgetReached) {
            // A free service that failed in the middle of the work is not asked the same again.
            if (tookOver) throw told.stopped(reached, true)
            follow(reached, messages, tools, toolChoice) ?: throw told.stopped(reached, free != null)
        }
    }

    private suspend fun follow(reached: SpendMeter.BudgetReached, messages: JSONArray, tools: JSONArray,
                               toolChoice: String): ModelTurn? {
        val ready = free?.canGoOn() == true
        if (ready && !told.moving(reached)) throw told.untold(reached)
        allowed()
        return free?.takeOver(messages, tools, toolChoice, outage = false)
    }

    companion object {
        /** At his budget such work may still be done by a free service. */
        fun freeReady(context: Context): Boolean = FreeChatRoutes.unattended(context)?.canGoOn() == true

        fun of(context: Context, paid: LLMProvider, told: ServiceTold = ServiceTold.of(context),
               allowed: () -> Unit = {}) = BudgetHandover(paid, FreeChatRoutes.unattended(context), told,
            { FreeProviderPolicy(context).mode == ProviderMode.FREE_ONLY }, allowed)
    }
}
