package org.ecangi.agent

import java.util.concurrent.Executors

/** Application-lifetime task executor; not owned by a rotating Activity. */
object AgentTaskWorkers {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "IgnacioAgentTaskWorker").apply { isDaemon = false }
    }
    fun execute(work: () -> Unit) = executor.execute(work)
}
