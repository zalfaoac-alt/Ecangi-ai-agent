package org.ecangi.agent.iaaa

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.modules.WorkLease
import org.ecangi.agent.iaaa.deepmemory.MemoryReplayFence
import org.ecangi.agent.iaaa.deepmemory.MemoryWirePermit
import org.json.JSONArray

/**
 * The one door every question to a model goes through, whatever stands behind it. Each adapter also guards its own
 * wire; this holds for any provider, a new one without guards included.
 */
internal object ModelGate {
    /**
     * Cancels when Stop was pressed or the owner switched this background work off. False when the one extra call after
     * two cut deep replies was already made: nothing more may be asked for this request, not even to repair its form.
     */
    suspend fun open(): Boolean {
        currentCoroutineContext().ensureActive()
        WorkLease.require()
        return currentCoroutineContext()[DeepThinking]?.lastCallUsed != true
    }
}

/** Asks this model through [ModelGate]. Only an adapter that passes a question on calls [LLMProvider.complete] itself. */
internal suspend fun LLMProvider.ask(messages: JSONArray, tools: JSONArray = JSONArray(),
                                     toolChoice: String = "none"): ModelTurn {
    if (!ModelGate.open()) throw ProviderFailure.LastTry()
    val context = currentCoroutineContext()
    val fence = context[MemoryReplayFence] ?: return complete(messages, tools, toolChoice)
    val (projected, wire) = fence.projectForWire(messages)
    val earlier = context[MemoryWirePermit]
    return withContext(MemoryWirePermit { earlier?.require(); wire.require() }) {
        complete(projected, tools, toolChoice)
    }
}
