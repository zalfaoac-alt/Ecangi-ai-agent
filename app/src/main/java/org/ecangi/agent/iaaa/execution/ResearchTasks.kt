package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.TaskMachine.Event
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.json.JSONObject
import java.util.UUID

/**
 * The owner's "مهمة خلفية" (one line per research step). It is stored and run like every other long task: the same
 * store, the same transitions, the same worker. Only the steps differ (ResearchStep).
 */
object ResearchTasks {
    const val CHECK = "every claim is quoted from a page read in this step"

    fun isResearch(t: ExecutionStore.Task) = t.steps.isNotEmpty() && t.steps.all { it.tool == ResearchStep.TOOL }

    /** Stores the owner's plan as a queued task (1 to 12 lines, each a research step). */
    fun create(store: ExecutionStore, text: String): ExecutionStore.Task {
        val lines = ResearchStep.plan(text)
        val task = store.create(lines.first().take(80), text, lines.map { line ->
            ExecutionStore.Step(UUID.randomUUID().toString(), line.take(80), ResearchStep.TOOL,
                JSONObject().put("instruction", line).toString(), CHECK)
        })
        return store.apply(task.id, Event.QUEUE) ?: task
    }

    fun all(store: ExecutionStore): List<ExecutionStore.Task> = store.all().filter(::isResearch)

    /** His Stop: nothing more runs; steps already done are kept. */
    /** Interrupts a step that is running right now (TaskRunner.cancel), then records the stop. */
    fun stop(store: ExecutionStore, id: String): Boolean = TaskRunner.cancel(store, id)

    fun resume(store: ExecutionStore, id: String): Boolean =
        store.apply(id, Event.RESUME, "resumed by the owner") != null

    /** Deleting a running task stops it first; a finished one is only removed. */
    fun delete(store: ExecutionStore, id: String): Boolean {
        val task = store.get(id) ?: return false
        if (!task.state.terminal) stop(store, id)
        return store.delete(id)
    }

    /** Pure: the owner-facing state of a research task (for the panel's sections). */
    fun section(t: ExecutionStore.Task): String = when (t.state) {
        State.COMPLETED -> "completed"
        State.CANCELLED -> "cancelled"
        else -> "incomplete"
    }
}
