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
        "recall" to Level.READ, "research_library" to Level.READ, "use_skill" to Level.READ,
            "check_link" to Level.READ, "read_saved_file" to Level.READ, "read_document" to Level.READ,
        "save_to_file" to Level.REVERSIBLE, "remember" to Level.REVERSIBLE,
        "forget" to Level.PER_OPERATION)

    /** null = unknown tool: refused when the plan is checked. */
    fun levelOf(tool: String): Level? = if (tool.startsWith("task_") || tool.startsWith("goal_")) null else
        CORE[tool] ?: when (ActionGate.categoryOf(tool)) {
        ActionGate.Category.READ, ActionGate.Category.PRIVATE_READ -> Level.READ
        ActionGate.Category.DEVICE_REVERSIBLE -> Level.REVERSIBLE
        ActionGate.Category.EXTERNAL_COMM, ActionGate.Category.DEVICE_CONTROL -> Level.PER_OPERATION
        ActionGate.Category.OWNER_CONNECTOR, null -> null
    }

    // A read can be private, even when it causes no mutation. Enabling a new read tool never
    // grants it background access automatically; its data sensitivity must be considered here.
    private val BACKGROUND_PUBLIC_READS = setOf(
        "web_search", "read_web_page", "arithmetic", "get_time", "youtube_video"
    )

    /** In WorkManager only explicitly allowlisted public-data and local utility reads may run. */
    fun backgroundAllowed(tool: String): Boolean = tool in BACKGROUND_PUBLIC_READS && levelOf(tool) == Level.READ

    /** An approval of one outward/irreversible operation is good for this long, then he is asked again. */
    const val PER_OPERATION_VALID_MS = 30 * 60_000L

    private fun sha(s: String) = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it) }
    /** Exactly what one step does: its tool and its arguments (recipient, text, file, time…). */
    fun stepHash(s: ExecutionStore.Step) = sha(s.tool + "\n" + s.args)
    /** The whole plan as he saw it. */
    fun planHash(t: ExecutionStore.Task) = sha(t.steps.joinToString("\n") { it.tool + "\u0000" + it.args })

    /**
     * Does this step still need his approval before it runs? The approval is bound to exactly what he approved: the
     * plan (reversible steps, once per task) or this one operation with these arguments (and only for a while).
     */
    fun needsApproval(task: ExecutionStore.Task, step: ExecutionStore.Step, now: Long =
        System.currentTimeMillis()): Boolean = when (levelOf(step.tool)) {
        Level.READ -> false
        Level.REVERSIBLE -> task.approvedAt == null || task.approvedPlan != planHash(task)
        Level.PER_OPERATION -> step.approvedAt == null || step.approvedHash != stepHash(step) ||
            // Both clocks must agree: the date (never one still to come), and the time since then no one can set.
            now - step.approvedAt !in 0..PER_OPERATION_VALID_MS ||
            SteadyClock.approvalExpired(step.approvedSteady, PER_OPERATION_VALID_MS)
        null -> true
    }

    /** Changes something (not reading): never repeated on its own when its outcome is uncertain. */
    fun consequential(tool: String) = levelOf(tool) != Level.READ
}
