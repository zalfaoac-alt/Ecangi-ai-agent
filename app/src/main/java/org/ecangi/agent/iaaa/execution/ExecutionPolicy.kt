package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.governance.ActionGate

/**
 * Part 2 §2 + the owner's rule: "reading needs nothing; a reversible action needs one approval per task; an
 * irreversible or outward action needs approval per operation." The category comes from the app's own table
 * (ActionGate for phone tools, [CORE] for the built-in ones), never from the model's plan.
 */
object ExecutionPolicy {
    /**
     * FREE: runs without a confirmation button (reading, local changes, opening apps and screen control, which
     * still need the owner's own words). REVERSIBLE: kept for old plans, same as FREE. PER_OPERATION: needs his
     * button for each operation, only for outward or personal-obligation actions (messages, calls, sharing,
     * forgetting personal data).
     */
    enum class Level { READ, FREE, REVERSIBLE, PER_OPERATION }

    private val CORE = mapOf(
        "web_search" to Level.READ, "read_web_page" to Level.READ, "arithmetic" to Level.READ, "get_time" to Level.READ,
        "recall" to Level.READ, "read_saved_file" to Level.READ, "read_document" to Level.READ,
        "save_to_file" to Level.FREE, "remember" to Level.FREE,
        // Starting or planning a task writes to the task store, so it is a write, not a reading (audit F-S01).
        "task_start" to Level.FREE, "goal_plan" to Level.FREE,
        // Research reads public pages only (it cannot change anything): no button, may run with nobody watching.
        ResearchStep.TOOL to Level.READ,
        "forget" to Level.PER_OPERATION)

    /** null = unknown tool: refused when the plan is checked. */
    fun levelOf(tool: String): Level? = if (tool.startsWith("task_") || tool.startsWith("goal_")) null else CORE[tool] ?: when (ActionGate.categoryOf(tool)) {
        ActionGate.Category.READ, ActionGate.Category.PRIVATE_READ -> Level.READ
        ActionGate.Category.DEVICE_REVERSIBLE, ActionGate.Category.DEVICE_CONTROL -> Level.FREE
        ActionGate.Category.EXTERNAL_COMM -> Level.PER_OPERATION
        null -> null
    }

    /** Does a step with this tool make the task wait for the owner's button? Reading and FREE steps never do; unknown tools do. */
    fun needsOwnerConfirmation(tool: String): Boolean = levelOf(tool).let { it != Level.READ && it != Level.FREE }

    /** May run with nobody watching (WorkManager): reading public data only — anything that changes something waits for him. */
    fun backgroundAllowed(tool: String): Boolean = levelOf(tool) == Level.READ &&
        (CORE.containsKey(tool) || ActionGate.categoryOf(tool) == ActionGate.Category.READ)

    /** An approval of one outward/irreversible operation is good for this long, then he is asked again. */
    const val PER_OPERATION_VALID_MS = 30 * 60_000L
    /** One expiry rule for every approval (saved tasks, live voice, chat tools): the time since it was given. F-S02. */
    fun approvalInTime(givenAt: Long, now: Long): Boolean = now - givenAt <= PER_OPERATION_VALID_MS

    private fun sha(s: String) = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    /** Exactly what one step does: its tool and its arguments (recipient, text, file, time…). */
    fun stepHash(s: ExecutionStore.Step) = sha(s.tool + "\n" + s.args)
    /** The whole plan as he saw it. */
    fun planHash(t: ExecutionStore.Task) = sha(t.id + "\n" + t.steps.joinToString("\n") { it.tool + "\u0000" + it.args })

    /**
     * Does this step still need his approval before it runs? The approval is bound to exactly what he approved: the
     * plan (reversible steps, once per task) or this one operation with these arguments (and only for a while).
     */
    fun needsApproval(task: ExecutionStore.Task, step: ExecutionStore.Step, now: Long = System.currentTimeMillis()): Boolean = when (levelOf(step.tool)) {
        Level.READ, Level.FREE -> false
        Level.REVERSIBLE -> task.approvedAt == null || task.approvedPlan != planHash(task) || now - task.approvedAt > PER_OPERATION_VALID_MS
        Level.PER_OPERATION -> step.approvedAt == null || step.approvedHash != stepHash(step) || now - step.approvedAt > PER_OPERATION_VALID_MS
        null -> true
    }

    /** Changes something (not reading): never repeated on its own when its outcome is uncertain. */
    fun consequential(tool: String) = levelOf(tool) != Level.READ
}
