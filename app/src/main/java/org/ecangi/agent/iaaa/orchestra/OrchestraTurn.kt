package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** The tools proposed in one request of the owner and which of them were already used. It ends with the request. */
internal class OrchestraTurn : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<OrchestraTurn> {
        /** Called by the orchestrator after every tool call: learns from it and, when safe, names the replacement. */
        suspend fun after(call: NativeToolCall, record: ToolExecutionRecord, beganNanos: Long): ToolExecutionRecord {
            val experience = OrchestraModule.learning()
            val turn = coroutineContext[OrchestraTurn]
            return if (experience == null || turn == null) record
            else turn.observe(call, record, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - beganNanos), experience)
        }
    }

    private var plan: List<List<ToolOption>> = emptyList()
    private val used = mutableSetOf<String>()

    @Synchronized fun remember(options: List<List<ToolOption>>) { plan = options }

    /** "2.1" = the first option of step 2. */
    @Synchronized fun option(ref: String): ToolOption? {
        val (step, place) = ref.split('.').map { it.toIntOrNull() ?: 0 }.takeIf { it.size == 2 } ?: listOf(0, 0)
        return plan.getOrNull(step - 1)?.getOrNull(place - 1)
    }

    fun observe(call: NativeToolCall, record: ToolExecutionRecord, millis: Long,
        experience: ToolExperience): ToolExecutionRecord {
        val outcome = ToolOutcome.of(call, record) ?: return record
        outcome.good?.let { experience.record(outcome.key, it, millis) }
        val next = replacement(outcome)
        return if (next == null) record
        else record.copy(output = JSONObject(record.output).put("next_option", next).toString())
    }

    @Synchronized private fun replacement(outcome: ToolOutcome): JSONObject? {
        used += outcome.key
        val step = plan.indexOfFirst { row -> row.any { it.key == outcome.key } }
        if (!outcome.mayReplace || step < 0) return null
        val origin = plan[step].first { it.key == outcome.key }.origin
        val left = plan[step].withIndex().filter { it.value.key !in used && it.value.readiness != Readiness.LEAD_ONLY }
        val next = left.firstOrNull { it.value.origin != origin } ?: left.firstOrNull()
        return next?.let { (place, option) ->
            JSONObject().put("ref", "${step + 1}.${place + 1}").put("call", option.call)
                .put("note", "The failed call changed nothing. This tool can do the same step; read its input with " +
                    "tool_details, then call it. Its own approval still applies. Tell the owner you switched.")
        }
    }
}
