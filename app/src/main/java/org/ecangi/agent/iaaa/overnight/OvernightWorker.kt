package org.ecangi.agent.iaaa.overnight

import org.ecangi.agent.iaaa.QuietHours
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.BackgroundTaskWorker
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.provider.BoundMind
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.WebSearchNativeTool
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.ecangi.agent.iaaa.spend.SpendMeter
import java.time.Instant
import java.time.ZoneId

/**
 * One overnight move per run (see [OvernightRunner]). The step chain runs only while the phone charges on an
 * unmetered network; the closing run at the night's end has no constraints, so the morning brief is never held back.
 * A step is the same verified research as a background task: web search and page reading, both read-only, and only
 * sentences quoted from pages read in that step are kept.
 */
class OvernightWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    companion object {
        const val MODE = "overnight_mode"
        const val CLOSE = "close"
        const val MANUAL = "overnight_manual"
        private const val CHANNEL = "eagle_overnight"
        private const val NOTICE_ID = 7007

        /** Pure: how long to wait; never negative. */
        fun delayMillis(now: Instant, until: Instant): Long = maxOf(0L, until.toEpochMilli() - now.toEpochMilli())

        /** Pure: a step refused by the owner's budget waits for a later night instead of counting as failed. */
        fun waitsForBudget(error: Throwable): Boolean = error is SpendMeter.BudgetReached

        enum class StepResult { DONE, FAILED, WAITS_FOR_BUDGET, STOPPED }

        /**
         * One checkpointed step under the owner's Stop (ScreenPolicy.stoppable, the same cancellation the chat uses):
         * a Stop cancels the model call or page read in flight and reports [StepResult.STOPPED]; cancelling the worker
         * itself (unplugged, switched off) still cancels the worker. A failed step is paused with its reason and not
         * retried; a step refused by the budget goes back to waiting.
         */
        suspend fun runStep(tasks: BackgroundTaskStore, taskId: String, lease: String,
                            research: suspend (String) -> BackgroundTaskStore.Verified): StepResult {
            val outcome = runCatching {
                ScreenPolicy.stoppable {
                    BackgroundTaskWorker.advanceOne(tasks, taskId, lease) { instruction ->
                        val task = requireNotNull(tasks.get(taskId))
                        research(BackgroundTaskWorker.promptWithCheckpoints(task, instruction))
                    }
                }
            }
            val error = outcome.exceptionOrNull() ?: return StepResult.DONE
            return when {
                error is CancellationException && currentCoroutineContext().isActive -> StepResult.STOPPED
                error is CancellationException -> throw error
                else -> {
                    val reason = if (error is OvernightAuthorization.Refused) error.code
                    else BackgroundTaskWorker.failureReason(error as? Exception ?: Exception(error))
                    tasks.pause(taskId, lease, reason)
                    val waits = waitsForBudget(error) && tasks.resume(taskId)
                    if (waits) StepResult.WAITS_FOR_BUDGET else StepResult.FAILED
                }
            }
        }
    }

    /** True for the owner's "work now" run; it is carried on to the next step of the same session. */
    private var manual = false

    override suspend fun doWork(): Result {
        val audit = inputData.getString(SelfCheckBoundary.AUDIT_ID)
        if (SelfCheckBoundary.effectsBlocked(currentCoroutineContext(), audit)) {
            return Result.failure(workDataOf("code" to SelfCheckBoundary.BLOCKED))
        }
        val app = applicationContext
        org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(app)
        org.ecangi.agent.iaaa.diag.Diagnostics.install(app)
        org.ecangi.agent.iaaa.modules.ModuleRegistry.forApp(app)   // the owner's switches and Stop, restored
        manual = inputData.getBoolean(MANUAL, false)
        val input = OvernightModule.inputs(app).copy(manual = manual)
        val now = input.now
        val tasks = OvernightModule.tasks(app)
        val store = OvernightModule.store(app)
        val closing = inputData.getString(MODE) == CLOSE
        if (closing && store.snapshot().night != null) OvernightModule.cancelSteps(app)
        val runner = OvernightRunner(tasks, store)
        val low = manual && !closing && OvernightManual.batteryTooLow(app)
        val first = when {
            closing -> runner.close(input)
            low -> runner.stop(input, OvernightPolicy.BATTERY_LOW)
            else -> runner.next(input, id.toString())
        }
        act(first, now, runner, tasks, store)
        return Result.success()
    }

    private suspend fun act(action: OvernightRunner.Action, now: Instant, runner: OvernightRunner,
                            tasks: BackgroundTaskStore, store: OvernightStore) {
        when (action) {
            is OvernightRunner.Action.RunStep -> {
                action.closeAt?.let { OvernightModule.scheduleClose(applicationContext, delayMillis(now, it)) }
                val result = runStep(tasks, action.taskId, id.toString()) { research(it, action.taskId, tasks, store) }
                store.countStep()
                if (result == StepResult.STOPPED) {
                    // Durable before anything else: a quick re-enable must not reclaim the step that was cut short.
                    val stopped = runner.stop(OvernightModule.inputs(applicationContext), OvernightPolicy.STOPPED)
                    act(stopped, now, runner, tasks, store)
                } else {
                    OvernightModule.schedule(applicationContext, 0L, fromWorker = true, manual = manual)
                }
            }
            is OvernightRunner.Action.Wait ->
                OvernightModule.schedule(applicationContext, delayMillis(now, action.until), fromWorker = true)
            is OvernightRunner.Action.Finished -> {
                if (action.briefReady) store.snapshot().last?.let { notifyBrief(MorningBrief.build(it, tasks::get,
                    ZoneId.systemDefault())) }
                action.resumeAt?.let {
                    OvernightModule.schedule(applicationContext, delayMillis(now, it), fromWorker = true)
                }
            }
            OvernightRunner.Action.Idle -> Unit
        }
    }

    private suspend fun research(prompt: String, taskId: String, tasks: BackgroundTaskStore,
                                 store: OvernightStore): BackgroundTaskStore.Verified {
        val app = applicationContext
        val meter = SpendMeter.Store(app)
        val bound = BoundMind.now(app)
        val mind = bound.own
        val authorization = OvernightAuthorization(
            { store.snapshot().providers[taskId] }, { bound.idIfCurrent() },
            { meter.status(SpendMeter.account(it)) }, {
                !ScreenPolicy.stopped.get() && tasks.get(taskId)?.let {
                    it.state == BackgroundTaskStore.State.RUNNING && it.lease == id.toString()
                } == true &&
                    org.ecangi.agent.iaaa.modules.ModuleRegistry.activeOrNull()?.isEnabled(OvernightModule.ID) == true
            }, mind?.prices ?: OvernightAuthorization.DEEPSEEK_PRICES
        )
        authorization.requireAuthorized()
        val tools = listOf<NativeTool>(
            WebSearchNativeTool(tavilyKey = { "" }), // paid key off; keyless search still runs
            ModelProviderFactory.createReadWebTool(SourceLedger(app.filesDir)),
        )
        val permissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
        val recordUnknown: (String) -> Unit = { meter.record(SpendMeter.account(it), Instant.now(), null) }
        val primary = authorization.wireGuard(recordUnknown).let { wire ->
            val reply = authorization.responseGuard(recordUnknown)
            mind?.provider(app, wire, reply) ?: ModelProviderFactory.deepSeek(app, wire, reply)
        }
        val response = NativeToolOrchestrator(authorization.model(primary), tools, permissions, allowModules = false)
            .run(prompt)
        currentCoroutineContext().ensureActive()
        val sources = AnswerSourceFlow().sessionSources(response.toolResults)
        return BackgroundTaskWorker.verifiedFinal(response.text, sources)
    }

    private fun notifyBrief(text: String) {
        val app = applicationContext
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val manager = app.getSystemService(NotificationManager::class.java)
        if (!granted || manager == null) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Eagle overnight",
            NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(app, NOTICE_ID, Intent(app, CleanChatActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notice = Notification.Builder(app, QuietHours.channelFor(app, CHANNEL))
            .setSmallIcon(android.R.drawable.ic_menu_agenda)
            .setContentTitle("Eagle: morning brief")
            .setContentText(text.lineSequence().drop(1).firstOrNull() ?: text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(open).setAutoCancel(true)
            .build()
        manager.notify(NOTICE_ID, notice)
    }
}
