package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.modules.ModulePermit
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.ScreenPolicy

/**
 * Runs long tasks with nobody watching (WorkManager survives the app being closed and the phone restarting).
 * One unique worker at a time, so a task left RUNNING is one whose worker died: its step is taken again.
 * A bounded number of steps per run; then it schedules itself for the next due task and tells the owner what
 * needs him or what finished.
 */
class ExecutionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        const val MAX_STEPS_PER_RUN = 25
        /** Pure: tasks this run should try now. */
        fun due(tasks: List<ExecutionStore.Task>, now: Long) = TaskOrder.order(tasks.filter {
            it.state == State.QUEUED || it.state == State.VERIFYING ||
                (it.state == State.RETRYING && TaskRunner.retryDue(it, now))
        }, tasks)   // T7: only tasks whose dependencies are done; higher priority and nearer deadline first
    }

    override suspend fun doWork(): Result {
        if (SelfCheckBoundary.effectsBlocked(kotlin.coroutines.coroutineContext, inputData.getString(SelfCheckBoundary.AUDIT_ID)))
            return Result.failure(androidx.work.workDataOf("code" to SelfCheckBoundary.BLOCKED))
        val ctx = applicationContext
        if (inputData.getBoolean(ExecutionTasks.ONLY_LOOK, false)) {
            ExecutionTasks.run(ctx)
            return Result.success()
        }
        ScreenPolicy.attach(ctx); org.ecangi.agent.iaaa.diag.Diagnostics.install(ctx)   // the owner's saved Stop is loaded before anything runs (fresh process after a restart)
        // Off: nothing runs and nothing is planned; switching the module on again plans the waiting tasks.
        val permit = runCatching { ModulePermit.take(ModuleRegistry.forApp(ctx), ExecutionModule.ID) }.getOrNull()
            ?: return Result.success()
        val store = ExecutionTasks.store(ctx)
        try {
            TaskRunner.recover(store, System.currentTimeMillis(), alive = id.toString())
            // T7: a task whose earlier task failed is never run on a broken basis; he is told and asked for a new plan.
            store.all().filter { !it.state.terminal && it.state != State.RUNNING }.forEach { t -> TaskOrder.blockedBy(t, store.all())?.let {
                store.apply(t.id, TaskMachine.Event.CANCEL, ExecutionStore.BLOCKED + " an earlier task of this goal did not complete — a new plan is needed")
                    ?.let { c -> TaskNotices.say(ctx, c) } } }
            goalUpkeep(ctx, store)
            // T7 resources: on low battery (not charging) background steps wait.
            if (!battery(ctx)) { ExecutionTasks.scheduleLater(ctx); return Result.success() }
            // A waiting task goes back in line only when what it waits for is back (the network really working, or a
            // recheck).
            val net = networkUp(ctx); val now = System.currentTimeMillis()
            store.all().filter { it.state == State.WAITING_FOR_RESOURCE &&
                RetryPolicy.resourceBack(it.current?.output.orEmpty(), net, now - it.updated) }
                .forEach { store.apply(it.id, TaskMachine.Event.RESOURCE_BACK, "resource back") }
            val tried = mutableSetOf<String>(); var moved = false
            var budget = MAX_STEPS_PER_RUN
            while (budget-- > 0 && permit.switchedOn()) {
                // A task that cannot move now is skipped, never retried in a loop and never blocking the others.
                val task = due(store.all(), System.currentTimeMillis()).firstOrNull { it.id !in tried } ?: break
                val env = TaskRunner.Env(attended = false, stopped = ScreenPolicy.stopped.get(), now = System.currentTimeMillis(),
                    jitter = Math.random(), stopNow = { ScreenPolicy.stopped.get() || !permit.switchedOn() })
                val out = TaskRunner.advance(store, task.id, id.toString(), env, ExecutionTools.executor(ctx, task, attended = false))
                if (out != TaskRunner.Outcome.STEP_DONE) tried += task.id
                if (out != TaskRunner.Outcome.NOTHING && out != TaskRunner.Outcome.RETRY_LATER) moved = true
                if (out != TaskRunner.Outcome.STEP_DONE && out != TaskRunner.Outcome.RETRY_LATER && out != TaskRunner.Outcome.NOTHING)
                    store.get(task.id)?.let { TaskNotices.say(ctx, it) }
            }
            if (!permit.switchedOn()) return Result.success()
            goalUpkeep(ctx, store)
            ExecutionTasks.schedule(ctx, minDelay = if (moved) 0 else 60_000)
        } catch (e: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) {
            // The task file cannot be opened right now (phone key unavailable): nothing is changed; try again later.
            ExecutionTasks.scheduleLater(ctx)
        }
        return Result.success()
    }

    /** Goal status follows its tasks; an overdue goal and a result waiting for his confirmation are told to him. */
    private fun goalUpkeep(ctx: Context, store: ExecutionStore) {
        val goals = ExecutionTasks.goals(ctx); val tasks = store.all(); val now = System.currentTimeMillis()
        goals.repair(tasks)
        goals.all().filter { it.status == GoalStore.Status.ACTIVE || it.status == GoalStore.Status.OVERDUE }.forEach { g ->
            val next = GoalStore.status(g, tasks, now)
            if (next != g.status) goals.save(g.copy(status = next))
            if (next == GoalStore.Status.REVIEW) TaskNotices.say(ctx, TaskNotices.GOAL + g.id,
                tr("انتهت خطة الهدف «%s» وكل نتائجها مثبتة. هل تحقّق الهدف فعلاً؟ افتح المهام وأكّد.", g.text.take(60)))
            if (next == GoalStore.Status.OVERDUE && g.status != GoalStore.Status.OVERDUE)
                        TaskNotices.say(ctx, TaskNotices.GOAL + g.id,
                tr("فات موعد الهدف «%s» ولم يكتمل. افتح إيجل: نكمل كما هو، أم نضع خطة جديدة؟", g.text.take(60)))
        }
        tasks.filter { !it.state.terminal }.flatMap { TaskOrder.awaitingConfirmation(it, tasks) }.distinctBy { it.id }.forEach { d ->
            TaskNotices.say(ctx, TaskNotices.CONFIRM + d.id,
                            tr("انتهت مهمة «%s» دون دليل مستقل على نتيجتها، والمهمة التالية تنتظر تأكيدك. " +
                "افتح المهام وتحقّق، ثم اضغط «النتيجة صحيحة، تابع».", d.goal.take(60))) }
    }

    private fun battery(ctx: Context): Boolean = runCatching {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        TaskOrder.batteryOk(bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY), bm.isCharging)
    }.getOrDefault(true)

    private fun networkUp(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        cm.getNetworkCapabilities(cm.activeNetwork)?.let { c ->
            // Audit P8-006: "validated" means Android has checked the internet really answers (not a dead Wi-Fi).
            c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) } == true
    }.getOrDefault(false)
}
