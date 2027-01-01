package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.ActionPolicy
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.cognitive.Situation
import org.ecangi.agent.iaaa.cognitive.TurnBrief
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.coroutineContext

/** The initial stored context belongs to the original turn permit, not a renewed switch. */
internal object InitialMemoryContext {
    suspend fun gather(context: Context, memory: SovereignMemory, prompt: String,
                       previous: List<ChatMessage>, base: JSONArray): DeepMemory.TurnMemory {
        val fence = requireNotNull(coroutineContext[MemoryReplayFence])
        val question = ActionPolicy.userQuestion(prompt)
        val confirmed = if (fence.initialAllowed()) DeepMemory.confirmed(context, coroutineContext[ChatProject]?.name)
            else emptyList()
        val fallback = when {
            MemoryBackup.restorePending(context) -> MemoryContextComposition.statusOnly(
                KnowledgeAuthority.Outcome.RESTORE_PENDING, KnowledgeAuthority.Health(restorePending = true))
            else -> MemorySwitch.NOTE
        }
        val mayRead = fence.initialAllowed()
        val memoryTurn = if (mayRead) DeepMemory.add(context, memory, prompt, previous, base)
            else DeepMemory.TurnMemory(JSONArray(base.toString()).put(JSONObject().put("role", "system").put("content", fallback)))
        if (mayRead) fence.appended(base.length(), memoryTurn.messages)
        val situation = Situation.attach(context, memory, memoryTurn.messages)
        val safeBrief = TurnBrief.attach(question, emptyList(), JSONArray()).getJSONObject(0)
        val complete = TurnBrief.attach(question, if (fence.initialAllowed()) confirmed else emptyList(), situation)
        val last = complete.getJSONObject(complete.length() - 1)
        if (last.toString() != safeBrief.toString()) fence.initial(last, safeBrief)
        return DeepMemory.TurnMemory(complete, if (fence.initialAllowed()) memoryTurn.reasonFacts else emptyList())
    }
}
