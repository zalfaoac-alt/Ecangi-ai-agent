package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** Follows the outside tool calls of one request of the owner. It ends with the request. */
internal class OrchestraTurn : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<OrchestraTurn> {
        /** Called by the orchestrator after every tool call: learns from it and, when safe, names the replacement. */
        suspend fun after(call: NativeToolCall, record: ToolExecutionRecord, beganNanos: Long): ToolExecutionRecord {
            val experience = OrchestraModule.learning()
            val turn = coroutineContext[OrchestraTurn]
            return if (experience == null || turn == null || ScreenPolicy.stopped.get()) record
            else turn.observe(call, record, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - beganNanos), experience)
        }
    }

    val plan = OrchestraPlan()
    @Volatile private var asked = false

    /** A card was shown during the current call: its duration is the owner's reading time, not the tool's speed. */
    fun waitedForOwner() { asked = true }

    fun observe(call: NativeToolCall, record: ToolExecutionRecord, millis: Long,
        experience: ToolExperience): ToolExecutionRecord {
        val speed = millis.takeIf { !asked }
        asked = false
        val outcome = ToolOutcome.of(call, record) ?: return record
        outcome.good?.let { experience.record(outcome.key, it, speed) }
        val next = plan.settle(outcome)
        return if (next == null) record
        else record.copy(output = JSONObject(record.output).put(next.first, next.second).toString())
    }
}
