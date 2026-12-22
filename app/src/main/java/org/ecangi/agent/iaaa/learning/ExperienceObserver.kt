package org.ecangi.agent.iaaa.learning

import android.content.Context
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.governance.ApprovalPolicy
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.io.File
import java.time.LocalDateTime

/** Turns one finished chat request into counts. It reads the native records of the run, never the model's words. */
object ExperienceObserver {
    /** A tool that never ran, or was stopped, says nothing about how well it works. */
    private val notAnExperience = Regex("\"code\"\\s*:\\s*\"(?:APPROVAL_DENIED|CANCELLED|STOPPED_BY_OWNER)\"")

    /** Pure: how this call ended, or null when it teaches nothing. */
    internal fun outcome(r: ToolExecutionRecord): Outcome? {
        val status = r.actionVerdict?.status
        return when {
            r.output == ApprovalPolicy.DENIED_BY_OWNER -> Outcome.DECLINED
            r.output.startsWith("TOOL_FAILED:") -> Outcome.FAILED
            // Blocked by a rule, unknown tool, module off, repeated read: the tool itself was not run.
            !r.transportSuccess || ActionGate.isRefusal(r.output) || notAnExperience.containsMatchIn(r.output) -> null
            status == StepVerifier.Status.UNCONFIRMED -> null
            r.success && status != StepVerifier.Status.FAILED -> Outcome.WORKED
            else -> Outcome.FAILED
        }
    }

    /**
     * Pure: one outcome per tool for the whole request. His refusal outweighs the rest; a tool that worked at last
     * worked. Ten failed pages in one request are one experience, not ten.
     */
    internal fun outcomes(records: List<ToolExecutionRecord>): Map<String, Outcome> {
        val order = listOf(Outcome.DECLINED, Outcome.WORKED, Outcome.FAILED)
        return records.filter { ExperienceStore.validTool(it.name) }
            .mapNotNull { r -> outcome(r)?.let { r.name to it } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, all) -> order.first { it in all } }
    }

    fun store(context: Context): ExperienceStore {
        DeviceKey.init(context)
        return ExperienceStore(File(context.filesDir, ExperienceStore.FILE_NAME))
    }

    /**
     * Records [answer] and hands it back unchanged. Observing never breaks or delays a reply with an error: when the
     * switch is off, Stop is on, or memory is being restored or unreadable, nothing is recorded.
     */
    fun observed(context: Context, answer: AgentAnswer, now: LocalDateTime = LocalDateTime.now()): AgentAnswer {
        runCatching {
            val on = ModuleRegistry.activeOrNull()?.isEnabled(LearningModule.ID) == true
            if (on && !ScreenPolicy.stopped.get()) MemoryBackup.stableLocalMemory(context, Unit) {
                store(context).record(now.toLocalDate(), DayPart.of(now.hour), outcomes(answer.toolResults))
            }
        }
        return answer
    }
}
