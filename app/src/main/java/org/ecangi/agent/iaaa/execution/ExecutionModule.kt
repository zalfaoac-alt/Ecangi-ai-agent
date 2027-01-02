package org.ecangi.agent.iaaa.execution

import android.content.Context
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.actions.ActionUndo
import org.ecangi.agent.iaaa.actions.UndoWays
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject

/**
 * Long tasks from the chat: task_start turns the owner's request into a checked plan (TaskPlanner) and saves it;
 * nothing that changes anything runs before his approval in the Tasks panel. task_status reads progress.
 * task_start only runs when his own words asked for a task (ActionGate + PhoneIntents "task_start").
 */
class ExecutionModule(context: Context) : AgentModule {
    companion object {
        const val ID = "long_tasks"
        /** The registry cancels work with this tag when the owner switches the module off. */
        const val TAG = "ignacio-module:$ID"

        /** Pure: what the chat says after a plan is saved (levels from ExecutionPolicy, never from the model). */
        fun summary(task: ExecutionStore.Task): String = JSONObject().put("taskId", task.id).put(
            "state", task.state.name)
            .put("steps", JSONArray().apply { task.steps.forEach { s -> put(JSONObject().put("title", s.title)
                .put("tool", s.tool)
                .put("approval", when (ExecutionPolicy.levelOf(s.tool)) { ExecutionPolicy.Level.READ -> "none"
                    ExecutionPolicy.Level.REVERSIBLE -> "once for the task"; else -> "each time" })) } })
            .put("note", if (task.state == TaskMachine.State.WAITING_FOR_APPROVAL)
                "Saved. Nothing runs until the owner approves it in the Tasks panel (المهام). Tell him that, in his language."
                else "Saved and started in the background; the owner gets a notification when it finishes or needs him.").toString()
    }

    private val app = context.applicationContext
    override val id = ID
    override val name = "المهام الطويلة / Long tasks"
    override val description =
        "Plans a multi-step task, runs it step by step in the background, verifies each step and reports."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()

    private fun tool(name: String, description: String, schema: String, run: suspend (JSONObject) -> String) =
        object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject): String = runCatching { run(arguments) }
            .getOrElse { failure ->
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                ScreenPolicy.error("INVALID_ARGUMENT", failure.message ?: "failed")
            }
    }

    override val tools: List<NativeTool> = listOf(
        tool("task_start", "Start a long multi-step task the owner asked for (research then save a report, several " +
            "lookups…). " +
            "Give the plan: {\"goal\",\"steps\":[{\"title\",\"tool\",\"args\",\"check\"}]}, each step one tool call, at most 20. " +
            "Steps that change something wait for the owner's approval.",
            """{"type":"object","properties":{"goal":{"type":"string"},"steps":{"type":"array","items":{"type":"object"}}},"required":["goal","steps"]}""") { a ->
            val offered = ExecutionTools.offered(app)
            when (val plan = TaskPlanner.check(a.toString(), offered)) {
                is TaskPlanner.Result.Rejected -> ScreenPolicy.error("INVALID_PLAN", plan.reasons.joinToString(" "))
                is TaskPlanner.Result.Ok -> {
                    // His words, with the message before them when this one is a short follow-up ("yes, do it").
                    val owner = kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner]
                        ?.let { listOf(it.earlier, it.text).filter(String::isNotBlank).joinToString("\n") }.orEmpty()
                    val store = ExecutionTasks.store(app)
                    val project = kotlin.coroutines.coroutineContext[ChatProject]?.name.orEmpty()
                    val moved = queue(store, store.create(plan.goal, owner, plan.steps, project = project))
                    if (moved.state == TaskMachine.State.QUEUED) ExecutionTasks.schedule(app)
                    summary(moved)
                }
            }
        },
        tool("goal_plan", "Plan a larger GOAL the owner set as several tasks that may wait for each other: " +
            "{\"goal\",\"criteria\"(how we know it is achieved),\"deadline\":\"YYYY-MM-DD\" or with the hour he gave \"YYYY-MM-DDTHH:MM\"(optional),\"goal_id\"+\"reason\"(only when replanning an existing goal)," +
            "\"tasks\":[{\"goal\",\"priority\":\"high|normal|low\",\"after\":[task numbers it waits for, 1 = first],\"steps\":[...]}]}. " +
            "At most 8 tasks. Each task's actions still wait for the owner's approval; a new plan after a failure is approved again.",
            """{"type":"object","properties":{"goal":{"type":"string"},"criteria":{"type":"string"},"reason":{"type":"string"},"deadline":{"type":"string"},"goal_id":{"type":"string"},"tasks":{"type":"array","items":{"type":"object"}}},"required":["goal","tasks"]}""") { a ->
            when (val plan = GoalPlanner.check(a.toString(), ExecutionTools.offered(app))) {
                is GoalPlanner.Result.Rejected -> ScreenPolicy.error("INVALID_PLAN", plan.reasons.joinToString(" "))
                is GoalPlanner.Result.Ok -> {
                    val owner = kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner]
                        ?.let { listOf(it.earlier, it.text).filter(String::isNotBlank).joinToString("\n") }.orEmpty()
                    val store = ExecutionTasks.store(app); val goals = ExecutionTasks.goals(app)
                    val old = goals.get(plan.goalId)
                    val version = maxOf(old?.version ?: 0, store.all().filter { it.goalId == plan.goalId }
                        .maxOfOrNull { it.planVersion } ?: 0) + 1
                    val reason = a.optString("reason").trim().take(300)
                    val criteria = a.optString("criteria").trim().take(500).ifBlank { old?.criteria.orEmpty() }
                    val reasons = (old?.reasons.orEmpty() + listOfNotNull(reason.ifBlank { null }?.let {
                        "v$version: $it" })).takeLast(10)
                    val metadata = JSONObject().put("text", ExecutionStore.clean(plan.goal, 500)).put(
                        "criteria", ExecutionStore.clean(criteria, 500)).put(
                        "reasons", JSONArray(reasons.map { ExecutionStore.clean(it, 300) })).put(
                        "created", old?.created ?: 0).toString()
                    val project = kotlin.coroutines.coroutineContext[ChatProject]?.name.orEmpty()
                    val saved = store.replacePlan(plan.items.map { ExecutionStore.Spec(it.goal, it.steps, it.priority,
                        it.after) },
                        owner, plan.goalId, version, plan.deadline ?: old?.deadline, goalMetadata = metadata, project =
                            project) {
                        t -> t.steps.any { ExecutionPolicy.levelOf(it.tool) != ExecutionPolicy.Level.READ } }
                        // A step that may be acting now is settled first — never two plans at once, never a repeat.
                        ?: return@tool ScreenPolicy.error("SETTLE_FIRST",
                            "A step of this goal is running or its outcome is unknown. " +
                            "Ask the owner to settle it in the Tasks panel (المهام) before a new plan replaces it.")
                    goals.save(GoalStore.Goal(plan.goalId, plan.goal, a.optString("criteria").trim().take(500)
                        .ifBlank { old?.criteria.orEmpty() },
                        GoalStore.Status.ACTIVE, version, (old?.reasons.orEmpty() + listOfNotNull(
                            reason.ifBlank { null }?.let { "v$version: $it" })).takeLast(10),
                        plan.deadline ?: old?.deadline, plan.items.sumOf { it.steps.size }, old?.created ?: 0))
                    ExecutionTasks.schedule(app)
                    JSONObject().put("goalId", plan.goalId).put("planVersion", version).put(
                        "tasks", JSONArray().apply { saved.forEach { put(JSONObject(summary(it))) } })
                        .put("note", "Saved as ${saved.size} tasks (plan v$version${if (version > 1) ", the previous plan's waiting tasks were cancelled" else ""}). " +
                            "Tasks with actions wait for the owner's approval in the Tasks panel (المهام); each task starts only after the tasks it " +
                            "waits for are done and proven (or confirmed by him). Tell him that, in his language.")
                                .toString()
                }
            }
        },
        tool("task_status", "Progress of the owner's long tasks: state and a per-step report (✓ verified, ✗ failed, " +
            "… pending).",
            """{"type":"object","properties":{}}""") { _ ->
            val project = kotlin.coroutines.coroutineContext[ChatProject]?.name.orEmpty()
            JSONObject().put("tasks", JSONArray().apply { ExecutionTasks.store(app).all().filter {
                it.project == project }.takeLast(10).forEach { t ->
                put(JSONObject().put("goal", t.goal).put("state", t.state.name).put("report", StepVerifier.report(t))
                    .put("goalId", t.goalId).put("priority", t.priority).put("waitsFor", t.dependsOn.size)) } })
                        .toString()
        },
        ActionUndo.Tool { UndoWays.forApp(app) })
    /** A saved plan with any action waits for his approval; a reading-only plan is queued. */
    private fun queue(store: ExecutionStore, created: ExecutionStore.Task): ExecutionStore.Task {
        val needs = created.steps.any { ExecutionPolicy.levelOf(it.tool) != ExecutionPolicy.Level.READ }
        return store.apply(created.id, if (needs) TaskMachine.Event.NEEDS_APPROVAL else TaskMachine.Event.QUEUE,
            if (needs) "plan shown to the owner" else "reading only") ?: created
    }

    override val toolPermissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
    override fun start() = Unit
    override val workTag = TAG
    /** Tasks that waited while the module was off go on; their approvals are checked again as always. */
    override fun resumed() { ExecutionTasks.schedule(app) }
    override fun stop() = Unit
}
