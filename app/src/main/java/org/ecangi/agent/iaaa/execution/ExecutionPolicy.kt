package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.governance.ActionGate

/**
 * Part 2 §2 + the owner's rule: "reading needs nothing; a reversible action needs one approval per task; an
 * irreversible or outward action needs approval per operation." The category comes from the app's own table
 * (ActionGate for phone tools, [CORE] for the built-in ones), never from the model's plan.
 */
object ExecutionPolicy {
    enum class Level { READ, REVERSIBLE, PER_OPERATION }

    private val CORE = mapOf(
        "web_search" to Level.READ, "read_web_page" to Level.READ, "arithmetic" to Level.READ, "get_time" to Level.READ,
        "recall" to Level.READ, "read_saved_file" to Level.READ, "read_document" to Level.READ,
        "save_to_file" to Level.REVERSIBLE, "remember" to Level.REVERSIBLE,
        "forget" to Level.PER_OPERATION)

    /** null = unknown tool: refused when the plan is checked. */
    fun levelOf(tool: String): Level? = if (tool.startsWith("task_")) null else CORE[tool] ?: when (ActionGate.categoryOf(tool)) {
        ActionGate.Category.READ, ActionGate.Category.PRIVATE_READ -> Level.READ
        ActionGate.Category.DEVICE_REVERSIBLE -> Level.REVERSIBLE
        ActionGate.Category.EXTERNAL_COMM, ActionGate.Category.DEVICE_CONTROL -> Level.PER_OPERATION
        null -> null
    }

    /** May run with nobody watching (WorkManager): reading and the app's own files only; never the phone's screen or other people. */
    fun backgroundAllowed(tool: String): Boolean = CORE.containsKey(tool) && levelOf(tool) != Level.PER_OPERATION ||
        ActionGate.categoryOf(tool) == ActionGate.Category.READ

    /** Does this step still need his approval before it runs? */
    fun needsApproval(task: ExecutionStore.Task, step: ExecutionStore.Step): Boolean = when (levelOf(step.tool)) {
        Level.READ -> false
        Level.REVERSIBLE -> task.approvedAt == null
        Level.PER_OPERATION -> step.approvedAt == null
        null -> true
    }
}
