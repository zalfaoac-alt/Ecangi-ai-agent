package org.ecangi.agent.iaaa.overnight

import android.content.Context
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.provider.FreeChatRoutes
import org.ecangi.agent.iaaa.provider.PaidFirstRoute
import org.ecangi.agent.iaaa.provider.ServiceTold
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray

/**
 * One night step at the owner's budget (his rule of 31 December 2026): inside it his approved paid service works; at
 * its end, or while he has set none, he is told and a free service he consented to finishes the step. Nothing else
 * takes over: another failure stays a failure. [allowed] is asked before each request, so Stop holds here too.
 */
internal class OvernightHandover(private val paid: LLMProvider, private val free: PaidFirstRoute?,
                                 private val told: ServiceTold, private val freeOnly: () -> Boolean,
                                 private val allowed: () -> Unit) : LLMProvider {
    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
        allowed()
        if (free?.selectedName != null) return checkNotNull(free.attempt(messages, tools, toolChoice))
        return try {
            val instead = if (freeOnly()) free?.takeOver(messages, tools, toolChoice, outage = false) else null
            // Under "free only" the paid service refuses by itself, with the words he knows.
            instead ?: paid.complete(messages, tools, toolChoice)
        } catch (reached: SpendMeter.BudgetReached) {
            if (free?.canGoOn() == true) told.moving(reached)
            allowed()
            free?.takeOver(messages, tools, toolChoice, outage = false) ?: throw told.stopped(reached, free != null)
        }
    }

    companion object {
        /** At his budget a night may still be worked by a free service. */
        fun freeReady(context: Context): Boolean = FreeChatRoutes.unattended(context)?.canGoOn() == true
    }
}
