package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.ExecutionStore.Task
import org.ecangi.agent.iaaa.execution.TaskMachine.State

/**
 * Stage 4 T7 (priorities, dependencies, resources): which ready task runs first. A task runs only after every task it
 * depends on is COMPLETED; one whose dependency failed or was cancelled is blocked (never run on a broken basis) and
 * waits for a new plan approved by the owner. Higher priority first, then the nearer deadline, then the older task.
 */
object TaskOrder {
    const val HIGH = 2; const val NORMAL = 1; const val LOW = 0
    /** Below this battery level background steps wait unless the phone is charging. */
    const val LOW_BATTERY = 15

    private fun stateOf(id: String, all: List<Task>) = all.firstOrNull { it.id == id }?.state

    /** Audit T7-002: a task builds only on a result that was proven, or that he confirmed himself. */
    fun ready(task: Task, all: List<Task>) = task.dependsOn.all { d -> all.firstOrNull { it.id == d }
        ?.let { it.state == State.COMPLETED && (StepVerifier.allVerified(it) || it.resultConfirmed) } == true }

    /** Earlier tasks that finished without proof and wait for his confirmation before this one may start. */
    fun awaitingConfirmation(task: Task, all: List<Task>) = task.dependsOn.mapNotNull { d -> all.firstOrNull { it.id == d } }
        .filter { it.state == State.COMPLETED && !StepVerifier.allVerified(it) && !it.resultConfirmed }

    /** The dependency that can no longer complete (failed, cancelled or gone), or null. */
    fun blockedBy(task: Task, all: List<Task>): String? = task.dependsOn.firstOrNull { d ->
        stateOf(d, all).let { it == null || it == State.FAILED || it == State.CANCELLED }
    }

    fun order(due: List<Task>, all: List<Task>): List<Task> = due.filter { ready(it, all) }
        .sortedWith(compareByDescending<Task> { it.priority }.thenBy { it.deadline ?: Long.MAX_VALUE }.thenBy { it.created })

    fun batteryOk(percent: Int, charging: Boolean) = charging || percent < 0 || percent >= LOW_BATTERY

    fun priorityOf(word: String?): Int = when (word?.trim()?.lowercase()) {
        "high", "urgent", "عاجل", "عالية", "haute", "urgente" -> HIGH
        "low", "منخفضة", "basse" -> LOW
        else -> NORMAL
    }

    /** True when the "after" links between plan items (by index) loop back on themselves. */
    fun hasCycle(after: List<List<Int>>): Boolean {
        val state = IntArray(after.size)   // 0 new, 1 visiting, 2 done
        fun visit(i: Int): Boolean {
            if (state[i] == 1) return true
            if (state[i] == 2) return false
            state[i] = 1
            if (after[i].any { it in after.indices && visit(it) }) return true
            state[i] = 2; return false
        }
        return after.indices.any { visit(it) }
    }
}
