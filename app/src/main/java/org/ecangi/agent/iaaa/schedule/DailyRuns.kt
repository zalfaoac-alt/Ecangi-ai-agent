package org.ecangi.agent.iaaa.schedule

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** The daily tasks running now, so that switching reminders and daily tasks off ends them, not only the next ones. */
internal object DailyRuns {
    private val running: MutableSet<Job> = ConcurrentHashMap.newKeySet()

    /** Runs [work] in [context] only while [on]. Registered before asking, so no switch-off is missed. */
    suspend fun <T> whileOn(on: () -> Boolean, context: CoroutineContext, work: suspend () -> T): T = coroutineScope {
        val own = checkNotNull(coroutineContext[Job])
        running += own
        try {
            if (!on()) throw CancellationException("Daily tasks are switched off")
            withContext(context) { work() }
        } finally { running -= own }
    }

    fun endAll() = running.forEach { it.cancel(CancellationException("Daily tasks were switched off")) }
}
