package org.ecangi.agent.iaaa.overnight

import kotlinx.coroutines.ensureActive
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.composio.ComposioRun
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONObject
import org.json.JSONArray
import java.util.UUID
import kotlin.coroutines.coroutineContext

/** Rebinding a durable queued task is a new explicit foreground decision, never an unattended inference. */
internal class OvernightReauthorization(
    private val tasks: BackgroundTaskStore,
    private val store: OvernightStore,
    private val money: Money,
    private val approve: suspend (JSONObject) -> Boolean,
    private val fence: OvernightQueueFence = OvernightQueueFence(),
    private val wake: () -> Unit,
) {
    /** What his paid service may still spend, and whether a free one could work instead. */
    class Money(val status: (String) -> SpendMeter.Status?, val freeReady: () -> Boolean)

    suspend fun run(arguments: JSONObject, provider: String): String {
        val id = (arguments.opt("resume_task_id") as? String)?.takeIf { arguments.length() == 1 }
        val task = id?.let(tasks::get)
        val status = money.status(provider)
        val generation = fence.capture()
        return when {
            generation == null || task == null || !eligible(task, provider) ->
                OvernightModule.refusal("INVALID_ARGUMENTS", "Task is not waiting for provider reauthorization.")
            !available(status) ->
                OvernightModule.refusal(OvernightAuthorization.UNKNOWN_BUDGET,
                    "No budget is set, or it is reached or unknown, and no free service is ready.")
            else -> consent(task, provider, requireNotNull(status), generation)
        }
    }

    /**
     * New night work the owner asked for in his own words runs under his standing authorization: overnight_add is a
     * guarded FREE action (RunPolicy asks first after outside content or when unattended), so no repeated foreground
     * plan approval. Only the provider and his budget are checked, or that a free service can work without one.
     * Reauthorization still needs his approval.
     */
    fun authorizeNew(provider: String): Boolean =
        OvernightAuthorization.supported(provider) && available(money.status(provider))

    private fun budgetPreview(provider: String, shown: SpendMeter.Status, resumeId: String?) =
        JSONObject().put("provider", provider).put("resume_task_id", resumeId)
            .put("monthly_budget_usd", shown.budget?.let(SpendMeter::usd) ?: NO_BUDGET)
            .put("monthly_budget_usd_micros", shown.budget ?: JSONObject.NULL)
            .put("metered_month_usd_estimate", SpendMeter.usd(shown.month))
            .put("metered_month_usd_micros", shown.month)

    private suspend fun approveExact(preview: JSONObject): Boolean {
        val exact = preview.toString()
        return preview.toString(2).length <= PREVIEW_LIMIT && approve(preview) && preview.toString() == exact
    }

    private suspend fun approvePlan(steps: List<String>, provider: String, status: SpendMeter.Status,
                                    resumeId: String? = null): Boolean {
        val preview = budgetPreview(provider, status, resumeId).put("steps", JSONArray(steps))
        return if (preview.toString(2).length <= PREVIEW_LIMIT) approveExact(preview)
            else approveParts(steps, provider, status, resumeId)
    }

    /** Split at Unicode code points and show every ordered part. No clipping, no queue until every part is approved. */
    private suspend fun approveParts(steps: List<String>, provider: String, status: SpendMeter.Status,
                                     resumeId: String?): Boolean {
        val parts = steps.flatMapIndexed { index, step ->
            step.codePoints().toArray().asList().chunked(PART_CHARS).map { chars ->
                index to String(chars.toIntArray(), 0, chars.size)
            }
        }
        for ((index, part) in parts.withIndex()) {
            val preview = budgetPreview(provider, status, resumeId).put("step_number", part.first + 1)
                .put("part_number", index + 1).put("total_parts", parts.size).put("step_text", part.second)
            if (!approveExact(preview)) return false
        }
        return true
    }

    private fun eligible(task: BackgroundTaskStore.Task, provider: String): Boolean {
        val plan = store.snapshot()
        val waiting = task.state == BackgroundTaskStore.State.QUEUED && plan.providers[task.id] != provider
        val paused = task.state == BackgroundTaskStore.State.PAUSED &&
            OvernightAuthorization.needsReauthorization(task.errorCode)
        return OvernightAuthorization.supported(provider) && task.id in plan.queue && (waiting || paused)
    }

    private suspend fun consent(task: BackgroundTaskStore.Task, provider: String, shown: SpendMeter.Status,
                                generation: Long): String {
        val remaining = task.steps.drop(task.next).map { it.instruction }
        if (!approvePlan(remaining, provider, shown, task.id))
            return OvernightModule.refusal("APPROVAL_REQUIRED_OR_DENIED", "Provider reauthorization was not granted.")
        val fresh = money.status(provider)
        val unchanged = tasks.get(task.id) == task && eligible(task, provider) && available(fresh)
        return if (!unchanged || fresh?.budget != shown.budget)
            OvernightModule.refusal("INVALID_ARGUMENTS", "Provider, task or budget changed; review again.")
        else fence.commit(generation) { bind(task, provider) }
            ?: OvernightModule.refusal(OvernightAuthorization.INACTIVE, "Night work was stopped.")
    }

    private fun bind(task: BackgroundTaskStore.Task, provider: String): String {
        store.enqueue(task.id, provider)
        return if (task.state == BackgroundTaskStore.State.PAUSED && !tasks.resume(task.id))
            OvernightModule.refusal("INVALID_ARGUMENTS", "Task is no longer paused.")
        else {
            wake()
            JSONObject().put("success", true).put("task_id", task.id).put("provider", provider).toString()
        }
    }

    private fun available(status: SpendMeter.Status?): Boolean = status?.let {
        val known = !it.unknownMonth && !it.unknownToday
        val valid = it.day >= 0 && it.month >= 0
        valid && (known && !it.closed || it.closed && money.freeReady())
    } == true

    companion object {
        const val NO_BUDGET = "none set (no paid service is used; free services only)"
        private const val PREVIEW_LIMIT = 18_000
        private const val PART_CHARS = 2000

        private suspend fun attended() =
            coroutineContext[PhoneIntents.UnattendedKey] == null &&
                !coroutineContext[PhoneIntents.Owner]?.text.isNullOrBlank() &&
                !SelfCheckBoundary.effectsBlocked(coroutineContext) && !ScreenPolicy.stopped.get()

        suspend fun foregroundApproval(preview: JSONObject): Boolean {
            if (!attended()) return false
            val authorization = coroutineContext[ComposioRun]?.authorization ?: return false
            val exact = preview.toString()
            val call = NativeToolCall(UUID.randomUUID().toString(), OvernightModule.ADD, exact)
            val approved = authorization.approved(call, preview)
            coroutineContext.ensureActive()
            return approved && attended() && preview.toString() == exact
        }
    }
}

/** Queue commits and durable halt share the Stop monitor, with a generation for Stop/off followed by re-enable. */
internal class OvernightQueueFence {
    private var generation = 0L

    fun capture(): Long? = synchronized(ScreenPolicy) { generation.takeUnless { ScreenPolicy.stopped.get() } }

    fun halt(block: () -> Unit) = synchronized(ScreenPolicy) {
        generation++
        block()
    }

    suspend fun <T : Any> commit(expected: Long, block: () -> T): T? {
        val context = coroutineContext
        return synchronized(ScreenPolicy) {
            context.ensureActive()
            if (generation != expected || ScreenPolicy.stopped.get()) null else block()
        }
    }
}
