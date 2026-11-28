package org.ecangi.agent.iaaa.execution

import android.content.Context
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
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

        /** Pure: what the chat says after a plan is saved (levels from ExecutionPolicy, never from the model). */
        fun summary(task: ExecutionStore.Task): String = JSONObject().put("taskId", task.id).put("state", task.state.name)
            .put("steps", JSONArray().apply { task.steps.forEach { s -> put(JSONObject().put("title", s.title).put("tool", s.tool)
                .put("approval", when (ExecutionPolicy.levelOf(s.tool)) { ExecutionPolicy.Level.READ -> "none"
                    ExecutionPolicy.Level.REVERSIBLE -> "once for the task"; else -> "each time" })) } })
            .put("note", if (task.state == TaskMachine.State.WAITING_FOR_APPROVAL)
                "Saved. Nothing runs until the owner approves it in the Tasks panel (المهام). Tell him that, in his language."
                else "Saved and started in the background; the owner gets a notification when it finishes or needs him.").toString()
    }

    private val app = context.applicationContext
    override val id = ID
    override val name = "المهام الطويلة / Long tasks"
    override val description = "Plans a multi-step task, runs it step by step in the background, verifies each step and reports."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()

    private fun tool(name: String, description: String, schema: String, run: suspend (JSONObject) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject): String = runCatching { run(arguments) }
            .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; ScreenPolicy.error("INVALID_ARGUMENT", it.message ?: "failed") }
    }

    override val tools: List<NativeTool> = listOf(
        tool("task_start", "Start a long multi-step task the owner asked for (research then save a report, several lookups…). " +
            "Give the plan: {\"goal\",\"steps\":[{\"title\",\"tool\",\"args\",\"check\"}]}, each step one tool call, at most 20. " +
            "Steps that change something wait for the owner's approval.",
            """{"type":"object","properties":{"goal":{"type":"string"},"steps":{"type":"array","items":{"type":"object"}}},"required":["goal","steps"]}""") { a ->
            val offered = ExecutionTools.offered(app).keys
            when (val plan = TaskPlanner.check(a.toString(), offered)) {
                is TaskPlanner.Result.Rejected -> ScreenPolicy.error("INVALID_PLAN", plan.reasons.joinToString(" "))
                is TaskPlanner.Result.Ok -> {
                    // His words, with the message before them when this one is a short follow-up ("yes, do it").
                    val owner = kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner]
                        ?.let { listOf(it.earlier, it.text).filter(String::isNotBlank).joinToString("\n") }.orEmpty()
                    val store = ExecutionTasks.store(app)
                    val moved = queue(store, store.create(plan.goal, owner, plan.steps))
                    if (moved.state == TaskMachine.State.QUEUED) ExecutionTasks.schedule(app)
                    summary(moved)
                }
            }
        },
        tool("goal_plan", "Plan a larger GOAL the owner set as several tasks that may wait for each other: " +
            "{\"goal\",\"deadline\":\"YYYY-MM-DD\"(optional),\"goal_id\"(only when replanning an existing goal)," +
            "\"tasks\":[{\"goal\",\"priority\":\"high|normal|low\",\"after\":[task numbers it waits for, 1 = first],\"steps\":[...]}]}. " +
            "At most 8 tasks. Each task's actions still wait for the owner's approval; a new plan after a failure is approved again.",
            """{"type":"object","properties":{"goal":{"type":"string"},"deadline":{"type":"string"},"goal_id":{"type":"string"},"tasks":{"type":"array","items":{"type":"object"}}},"required":["goal","tasks"]}""") { a ->
            when (val plan = GoalPlanner.check(a.toString(), ExecutionTools.offered(app).keys)) {
                is GoalPlanner.Result.Rejected -> ScreenPolicy.error("INVALID_PLAN", plan.reasons.joinToString(" "))
                is GoalPlanner.Result.Ok -> {
                    val owner = kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner]
                        ?.let { listOf(it.earlier, it.text).filter(String::isNotBlank).joinToString("\n") }.orEmpty()
                    val store = ExecutionTasks.store(app); val ids = arrayOfNulls<String>(plan.items.size)
                    val saved = GoalPlanner.creationOrder(plan.items).map { i -> val item = plan.items[i]
                        val created = store.create(item.goal, owner, item.steps, plan.goalId, item.priority, item.after.map { a -> ids[a]!! }, plan.deadline)
                        ids[i] = created.id; queue(store, created) }
                    ExecutionTasks.schedule(app)
                    JSONObject().put("goalId", plan.goalId).put("tasks", JSONArray().apply { saved.forEach { put(JSONObject(summary(it))) } })
                        .put("note", "Saved as ${saved.size} tasks. Tasks with actions wait for the owner's approval in the Tasks panel (المهام); " +
                            "each task starts only after the tasks it waits for are done. Tell him that, in his language.").toString()
                }
            }
        },
        tool("task_status", "Progress of the owner's long tasks: state and a per-step report (✓ verified, ✗ failed, … pending).",
            """{"type":"object","properties":{}}""") { _ ->
            JSONObject().put("tasks", JSONArray().apply { ExecutionTasks.store(app).all().takeLast(10).forEach { t ->
                put(JSONObject().put("goal", t.goal).put("state", t.state.name).put("report", StepVerifier.report(t))
                    .put("goalId", t.goalId).put("priority", t.priority).put("waitsFor", t.dependsOn.size)) } }).toString()
        })
    /** A saved plan with any action waits for his approval; a reading-only plan is queued. */
    private fun queue(store: ExecutionStore, created: ExecutionStore.Task): ExecutionStore.Task {
        val needs = created.steps.any { ExecutionPolicy.levelOf(it.tool) != ExecutionPolicy.Level.READ }
        return store.apply(created.id, if (needs) TaskMachine.Event.NEEDS_APPROVAL else TaskMachine.Event.QUEUE,
            if (needs) "plan shown to the owner" else "reading only") ?: created
    }

    override val toolPermissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
    override fun start() = Unit
    override fun stop() = Unit
}
