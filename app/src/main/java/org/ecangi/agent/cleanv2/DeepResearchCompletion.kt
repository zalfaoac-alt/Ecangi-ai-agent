package org.ecangi.agent.cleanv2

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.AgentAnswer

/** A requested deep research run must not turn into an undisclosed ordinary answer. */
internal object DeepResearchCompletion {
    class Incomplete : Exception()

    suspend fun requireReport(run: suspend () -> AgentAnswer?): AgentAnswer {
        val report = try {
            run()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw Incomplete()
        }
        return report ?: throw Incomplete()
    }
}
