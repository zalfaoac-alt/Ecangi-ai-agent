package org.ecangi.agent.iaaa.learning

import android.content.Context
import org.ecangi.agent.cleanv2.TemporaryChat
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.diag.ToolFailureHistory.Code
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.governance.ApprovalPolicy
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import java.io.File
import java.time.LocalDateTime
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** Turns one finished chat request into counts. It reads the native records of the run, never the model's words. */
object ExperienceObserver {
    /**
     * Faults of the tool or its service. A wrong input, a missing item or a lost network is not one; nor (audit AL-03)
     * is a missing sign-in, a website that refuses robots, or a request the tool was never meant to do.
     */
    private val faults = setOf(Code.TIMEOUT, Code.RATE_LIMIT, Code.REMOTE_ERROR, Code.STORAGE_ERROR,
        Code.ALARM_REGISTRATION_FAILED)
    /** The tool refused what the model gave it: the model's mistake, not a weak tool. */
    private val badInput = setOf("TOOL_FAILED:IllegalArgumentException", "TOOL_FAILED:JSONException")

    /**
     * Only a refused action (call, delete, share, send) says he does not want it. Refusing a search, a page or a save
     * is about that text and his privacy; learning from it would teach Eagle to search or remember less.
     */
    private val actions = setOf(ApprovalPolicy.Tier.CONFIRM, ApprovalPolicy.Tier.STRICT)

    /** Pure: how this call ended, or null when it teaches nothing. Only a proven technical fault counts as failed. */
    internal fun outcome(r: ToolExecutionRecord): Outcome? {
        val status = r.actionVerdict?.status
        val crashed = r.output.startsWith("TOOL_FAILED:") && r.output !in badInput
        return when {
            r.output == ApprovalPolicy.DENIED_BY_OWNER ->
                Outcome.DECLINED.takeIf { ApprovalPolicy.tierOf(r.name) in actions }
            // Blocked by a rule, unknown tool, module off, repeated read: the tool itself was not run.
            !crashed && (!r.transportSuccess || ActionGate.isRefusal(r.output)) -> null
            status == StepVerifier.Status.UNCONFIRMED || status == StepVerifier.Status.PARTIAL -> null
            r.success && status != StepVerifier.Status.FAILED -> Outcome.WORKED
            else -> Code.of(r.output)?.takeIf { it in faults || (crashed && it == Code.TOOL_FAILED) }
                ?.let { Outcome.FAILED }
        }
    }

    /**
     * Pure: one outcome per tool for the whole request. What he ended with counts: a card he refused, then accepted
     * after a correction, is accepted. Ten failed pages in one request are one experience, not ten.
     */
    internal fun outcomes(records: List<ToolExecutionRecord>): Map<String, Outcome> {
        val order = listOf(Outcome.WORKED, Outcome.DECLINED, Outcome.FAILED)
        return records.filter { ExperienceStore.validTool(it.name) }
            .mapNotNull { r -> outcome(r)?.let { r.name to it } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, all) -> order.first { it in all } }
    }

    /**
     * Pure: only a request he typed and is waiting for says something about him. A scheduled task runs through the
     * same chat path every morning; counted, it would look like his own habit.
     */
    internal fun his(ctx: CoroutineContext): Boolean = ctx[PhoneIntents.UnattendedKey] == null &&
        ctx[TemporaryChat.Key] == null && ctx[SelfCheckBoundary.Key] == null &&
        !ctx[PhoneIntents.Owner]?.text.isNullOrBlank()

    private val keeper = ExperienceKeeper()

    fun store(context: Context): ExperienceStore {
        DeviceKey.init(context)
        return ExperienceStore(File(context.filesDir, ExperienceStore.FILE_NAME))
    }

    /**
     * Records [answer] and hands it back unchanged. Observing never breaks a reply: when nobody is waiting for the
     * answer, or [permit] (taken when the request began) no longer holds, there is nothing to record. While memory is
     * being restored or cannot be written, the observation is kept and counted later; what could not even be kept is
     * shown to the owner.
     */
    internal suspend fun observed(
        context: Context, answer: AgentAnswer, now: LocalDateTime = LocalDateTime.now(),
        permit: LearningPermit? = LearningPermit.of(ModuleRegistry.activeOrNull())
    ): AgentAnswer {
        val his = his(coroutineContext)
        if (his && permit != null) runCatching {
            keep(context, Observation(now.toLocalDate(), DayPart.of(now.hour), outcomes(answer.toolResults)), permit)
        }
        return answer
    }

    /** Counted now, or kept for later while memory is being restored. */
    internal fun keep(context: Context, seen: Observation, permit: LearningPermit) {
        keeper.arrived(seen, permit)
        val counts = store(context)
        val counted = MemoryBackup.stableLocalMemory(context, false) {
            keeper.count(counts, inbox(context), seen, permit)
            true
        }
        if (!counted) keeper.defer(inbox(context), seen, permit)
    }

    /** Before a backup: false = something he authorized is in no storage yet, so no copy can be complete. */
    internal fun secured(context: Context): Boolean {
        DeviceKey.init(context)
        return keeper.secure(inbox(context))
    }

    /** At the end of a backup: [report] says it succeeded, and runs only if that is still true of all he authorized. */
    internal fun whenSecured(context: Context, report: () -> Unit): Boolean = keeper.whenSecured(inbox(context), report)

    /** His own tap: the counts and whatever waits to be counted. His rulings stay. */
    internal fun forget(context: Context) = keeper.forget(store(context), inbox(context))

    private fun inbox(context: Context) = ExperienceInbox(File(context.filesDir, ExperienceInbox.FILE_NAME))
}
