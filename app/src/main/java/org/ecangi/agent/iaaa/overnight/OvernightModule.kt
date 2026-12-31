package org.ecangi.agent.iaaa.overnight

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.provider.BudgetHandover
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Overnight work (phase 10). Research the owner leaves for the night runs between 12:00 AM and 7:00 AM while the
 * phone charges on Wi-Fi, preferring DeepSeek's off-peak price, and ends with a morning brief. Verified research
 * only: read-only tools, every kept sentence quoted from a page that was read; nothing is sent, bought or changed.
 * Queueing needs the owner's own words (ActionGate) and asks first after outside content was read (ApprovalPolicy),
 * so a page or a document can never queue night work.
 *
 * Stop: the owner's Stop (ScreenPolicy) and switching the module off both cancel the night's work for good. The
 * WorkManager work is cancelled (registry tag, [cancelWork]), a step in flight is cancelled through
 * ScreenPolicy.stoppable, and every waiting or running night task is cancelled in the task store before the Stop
 * call returns, so re-enabling, even at once, revives nothing.
 */
class OvernightModule internal constructor(
    private val tasks: BackgroundTaskStore,
    private val store: OvernightStore,
    private val zone: ZoneId,
    private val inputs: () -> OvernightRunner.Inputs = {
        OvernightRunner.Inputs(Instant.now(), zone, stopped = true, moduleEnabled = false, budgetReached = false,
            spendMicros = null)
    },
    private val cancelWork: () -> Unit = {},
    providerStatus: (String) -> SpendMeter.Status? = { null },
    approveReauthorization: suspend (JSONObject) -> Boolean = { false },
    private val manualFacts: (Int) -> OvernightManual.Facts =
        { OvernightManual.Facts(null, false, false, false, null, false, it) },
    private val wakeNow: () -> Unit = {},
    private val mind: () -> String = { ModelProviderFactory.PRIMARY_PROVIDER_ID },
    freeReady: () -> Boolean = { false },
    private val wake: () -> Unit,
) : AgentModule {
    constructor(context: Context) : this(tasks(context), store(context), ZoneId.systemDefault(),
        { inputs(context.applicationContext, readSwitch = false) }, { cancelWork(context.applicationContext) },
        { SpendMeter.Store(context.applicationContext).status(SpendMeter.account(it)) },
        OvernightReauthorization::foregroundApproval,
        { OvernightManual.facts(context, it) },
        { schedule(context.applicationContext, 0L, fromWorker = false, manual = true) },
        { ModelProviderFactory.primaryId(context.applicationContext) },
        { BudgetHandover.freeReady(context.applicationContext) },
        { schedule(context.applicationContext, 0L, fromWorker = false) }) {
        // On the Stop caller's thread, inside ScreenPolicy.stopAll: the night's tasks are cancelled in the task store
        // before stopAll returns, so an immediate re-enable, a worker tick or a process death cannot revive them.
        ScreenPolicy.addStopListener { stop -> if (stop) runCatching { halt(OvernightPolicy.STOPPED) } }
    }

    override val id = ID
    override val name = "Overnight work"
    override val description = "Runs research the owner leaves for the night while the phone charges on Wi-Fi, " +
        "keeps only findings backed by sources and leaves a morning brief."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()
    override fun start() = Unit

    /** Switching overnight work off: the registry cancels the work by its tag; the night's tasks are cancelled too. */
    override fun stop() = halt(OvernightPolicy.MODULE_OFF)

    /** Cancels the work, then every waiting or running night task, durably. */
    internal fun halt(reason: String) = fence.halt {
        // A list that cannot be written now still ends these tasks: the Stop is then recorded beside it.
        runCatching { cancelWork() }
        runCatching { OvernightRunner(tasks, store).stop(inputs(), reason) }
            .onFailure { tasks.endActive() }.getOrThrow()
    }

    override val tools: List<NativeTool> = listOf(
        tool(ADD, ADD_TEXT, ADD_SCHEMA) { add(it) },
        tool(STATUS, STATUS_TEXT, EMPTY_SCHEMA) { status() },
        tool(CANCEL, CANCEL_TEXT, CANCEL_SCHEMA) { cancel(it) },
        tool(OvernightManual.CHECK, CHECK_TEXT, EMPTY_SCHEMA) { OvernightManual.report(manualFacts(openTasks())) },
        tool(OvernightManual.RUN, RUN_TEXT, EMPTY_SCHEMA) { OvernightManual.start(manualFacts(openTasks()), wakeNow) },
    )

    override val toolPermissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }

    private val fence = OvernightQueueFence()
    private val reauthorization = OvernightReauthorization(tasks, store,
        OvernightReauthorization.Money(providerStatus, freeReady), approveReauthorization, fence, wake)

    private suspend fun add(arguments: JSONObject): String {
        val provider = mind()
        return when {
            arguments.has(RESUME_TASK_ID) -> reauthorization.run(arguments, provider)
            !OvernightAuthorization.supported(provider) ->
                refusal(OvernightAuthorization.REAUTHORIZE, "There is no metered primary provider for this night.")
            else -> queueValidated(arguments, provider)
        }
    }

    private suspend fun queueValidated(arguments: JSONObject, provider: String): String {
        val steps = stepsOf(arguments) ?: return refusal(INVALID, "Give \"steps\": 1 to " +
            "${BackgroundTaskStore.MAX_STEPS} instructions, each at most $MAX_STEP_CHARS characters.")
        return queue(steps, provider)
    }

    private suspend fun queue(steps: List<String>, provider: String): String {
        val generation = fence.capture()
        return if (generation == null || !reauthorization.authorizeNew(provider))
            refusal(OvernightAuthorization.UNKNOWN_BUDGET,
                "The owner set no monthly budget for his paid service, or it is reached or unknown, and no free " +
                    "service is ready; nothing was queued. Tell him, and that a budget or a free service is needed.")
        else fence.commit(generation) {
            val task = tasks.create(steps)
            store.enqueue(task.id, provider)
            wake()
            JSONObject().put(SUCCESS, true).put(TASK_ID, task.id).put("steps", steps.size)
                .put("queued_for_tonight", store.snapshot().queue.size).put("provider", provider)
                .put("runs", "Tonight between 12:00 AM and ${OvernightPolicy.END_HOUR}:00 AM, " +
                    "only while charging on Wi-Fi, within the owner's budget; at its end only a free service.")
                .put("note", "Tell the owner in his language: it runs tonight, keeps only findings backed by sources " +
                    "and he gets a morning brief. Nothing is sent or changed.").toString()
        } ?: refusal(OvernightAuthorization.INACTIVE, "Night work was stopped.")
    }

    private fun status(): String {
        val plan = store.snapshot()
        val provider = mind()
        val queued = JSONArray()
        plan.queue.mapNotNull { tasks.get(it) }.forEach { task ->
            queued.put(JSONObject().put(TASK_ID, task.id).put("state", task.state.name)
                .put("done_steps", task.steps.count { it.state == BackgroundTaskStore.StepState.COMPLETED })
                .put("steps", task.steps.size).put("verified_findings", task.steps.sumOf { it.citations.size })
                .put("error", task.errorCode.orEmpty()).put("provider", plan.providers[task.id] ?: JSONObject.NULL)
                .put("reauthorization_required", plan.providers[task.id] != provider ||
                    OvernightAuthorization.needsReauthorization(task.errorCode)))
        }
        val brief = plan.last?.let { MorningBrief.build(it, tasks::get, zone) }.orEmpty()
        return JSONObject().put(SUCCESS, true).put("queued", queued).put("night_in_progress", plan.night != null)
            .put("last_brief", brief).toString()
    }

    private val openTasks = {
        store.snapshot().queue.mapNotNull { tasks.get(it) }.count {
            it.state == BackgroundTaskStore.State.QUEUED || it.state == BackgroundTaskStore.State.RUNNING
        }
    }

    private fun cancel(arguments: JSONObject): String {
        val id = (arguments.opt(TASK_ID) as? String)?.takeIf { arguments.length() == 1 }
        if (id == null || !store.remove(id)) {
            return refusal("UNKNOWN_TASK", "No overnight task with this id is waiting; call $STATUS.")
        }
        tasks.cancel(id)
        return JSONObject().put(SUCCESS, true).put(TASK_ID, id).put("note", "Cancelled; it will not run.").toString()
    }

    private fun tool(name: String, text: String, schema: String, run: suspend (JSONObject) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, text, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject): String = runCatching { run(arguments) }.getOrElse {
            if (it is CancellationException) throw it
            refusal("FAILED", it.message ?: "failed")
        }
    }

    companion object {
        const val ID = "overnight"
        const val ADD = "overnight_add"
        const val STATUS = "overnight_status"
        const val CANCEL = "overnight_cancel"
        const val MAX_STEP_CHARS = 4000
        private const val WORK = "eagle-overnight"
        private const val CLOSE_WORK = "eagle-overnight-close"
        private const val TAG = "ignacio-module:$ID"
        private const val SUCCESS = "success"
        private const val TASK_ID = "task_id"
        private const val RESUME_TASK_ID = "resume_task_id"
        private const val INVALID = "INVALID_ARGUMENTS"
        private const val ADD_TEXT = "Queue research for tonight. Use when the owner asks for something to be done " +
            "overnight, tonight or while he sleeps, or for long research he does not need now. Give 1 to 12 steps; " +
            "each step is researched on the web and only sentences quoted from pages read are kept. Runs 12:00 AM " +
            "to 7:00 AM while the phone charges on Wi-Fi; a paid service works only inside his monthly budget. " +
            "If status says provider reauthorization is needed, " +
            "use resume_task_id only after the owner explicitly asks. " +
            "He gets a morning brief. Reading only: nothing is sent."
        private const val CHECK_TEXT = "Before working now instead of tonight: battery, network, today's cost and " +
            "what is queued. Call it when the owner asks to run queued night work now; tell him the facts first."
        private const val RUN_TEXT = "Run the queued night work now, ignoring the plugged-in, Wi-Fi and night-time " +
            "conditions. Only after overnight_run_now_check was shown to the owner and he agreed. Short and bounded; " +
            "never overrides Stop, his budget or any approval."
        private const val STATUS_TEXT = "Overnight work: what waits for tonight and the last morning brief."
        private const val CANCEL_TEXT = "Cancel one task waiting for tonight (task_id from overnight_status)."
        private const val ADD_SCHEMA = """{"type":"object","additionalProperties":false,"properties":{"steps":""" +
            """{"type":"array","minItems":1,"maxItems":12,"items":{"type":"string"}},""" +
            """"resume_task_id":{"type":"string"}},""" +
            """"oneOf":[{"required":["steps"]},{"required":["resume_task_id"]}]}"""
        private const val EMPTY_SCHEMA = """{"type":"object","properties":{},"additionalProperties":false}"""
        private const val CANCEL_SCHEMA = """{"type":"object","additionalProperties":false,""" +
            """"properties":{"task_id":{"type":"string"}},"required":["task_id"]}"""

        /** Pure: the steps the owner's request gave, or null when anything else or anything invalid was sent. */
        fun stepsOf(arguments: JSONObject): List<String>? {
            val list = (arguments.opt("steps") as? JSONArray)?.takeIf { arguments.length() == 1 }
            val raw = list?.let { items -> (0 until items.length()).map { items.opt(it) } }.orEmpty()
            val steps = raw.filterIsInstance<String>().map { it.trim() }
            val valid = steps.size == raw.size && steps.size in 1..BackgroundTaskStore.MAX_STEPS &&
                steps.all { it.isNotEmpty() && it.length <= MAX_STEP_CHARS }
            return steps.takeIf { valid }
        }

        fun refusal(code: String, reason: String): String =
            JSONObject().put(SUCCESS, false).put("error_code", code).put("reason", reason).toString()

        /** Night tasks live in their own sealed store, apart from daytime tasks the app resumes on opening. */
        fun tasks(context: Context) =
            BackgroundTaskStore(File(context.applicationContext.filesDir, "overnight").apply { mkdirs() })

        fun store(context: Context) = OvernightStore(File(context.applicationContext.filesDir, "overnight_plan.json"))

        /** The step chain: only while charging on an unmetered network. Inside a worker it queues after itself. */
        fun schedule(context: Context, delayMillis: Long, fromWorker: Boolean, manual: Boolean = false) {
            // A manual run needs only a connection; the owner chose it after seeing battery, network and cost.
            val constraints = if (manual) Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            else Constraints.Builder().setRequiresCharging(true).setRequiredNetworkType(NetworkType.UNMETERED).build()
            val request = OneTimeWorkRequestBuilder<OvernightWorker>().setConstraints(constraints)
                .setInputData(Data.Builder().putBoolean(OvernightWorker.MANUAL, manual).build())
                .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS).addTag(TAG).build()
            val policy = when {
                fromWorker -> ExistingWorkPolicy.APPEND_OR_REPLACE
                manual -> ExistingWorkPolicy.REPLACE
                else -> ExistingWorkPolicy.KEEP
            }
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, policy, request)
        }

        /** The closing run at the night's end has no constraints, so an unplugged phone never holds the brief back. */
        fun scheduleClose(context: Context, delayMillis: Long) {
            val request = OneTimeWorkRequestBuilder<OvernightWorker>()
                .setInputData(Data.Builder().putString(OvernightWorker.MODE, OvernightWorker.CLOSE).build())
                .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS).addTag(TAG).build()
            WorkManager.getInstance(context).enqueueUniqueWork(CLOSE_WORK, ExistingWorkPolicy.REPLACE, request)
        }

        fun cancelSteps(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK)
        }

        /** Stop: the step chain and the closing run both end. */
        fun cancelWork(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK)
            WorkManager.getInstance(context).cancelUniqueWork(CLOSE_WORK)
        }

        /**
         * What a run sees now. The cost reading is today's metered DeepSeek total, null when not fully priced. Reads
         * the registry without creating it (no lock taken from inside a module switch); a worker creates it first.
         * [readSwitch] is false for a stop: its reason is explicit, so no registry lock is taken inside
         * ScreenPolicy.stopAll.
         */
        fun inputs(context: Context, readSwitch: Boolean = true): OvernightRunner.Inputs {
            // A stop reads the provider the night was queued with, so it never waits for the key store.
            val provider = if (readSwitch) ModelProviderFactory.primaryId(context)
                else store(context).snapshot().providers.values.firstOrNull()
                    ?: ModelProviderFactory.PRIMARY_PROVIDER_ID
            return inputsOf(SpendMeter.Store(context).status(SpendMeter.account(provider)), ScreenPolicy.stopped.get(),
                readSwitch, provider) { ModuleRegistry.activeOrNull()?.isEnabled(ID) }
                .let {
                    it.copy(budgetReached = it.budgetReached && !(readSwitch && BudgetHandover.freeReady(context)))
                }
        }

        /** Pure: the switch is read only when [readSwitch]; a cost is passed on only when today is fully priced. */
        fun inputsOf(meter: SpendMeter.Status, stopped: Boolean, readSwitch: Boolean,
                     provider: String = SpendMeter.DEEPSEEK, switch: () -> Boolean?): OvernightRunner.Inputs =
            OvernightRunner.Inputs(Instant.now(), ZoneId.systemDefault(), stopped, readSwitch && switch() == true,
                meter.closed, meter.day.takeUnless {
                    meter.unknownToday || meter.unknownMonth || !OvernightAuthorization.supported(provider)
                }, provider)
    }
}
