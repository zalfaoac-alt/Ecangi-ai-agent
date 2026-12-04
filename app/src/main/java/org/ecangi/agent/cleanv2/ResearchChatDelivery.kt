package org.ecangi.agent.cleanv2

import android.content.Context
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.ActionPolicy
import org.ecangi.agent.iaaa.research.ResearchCheckpoint

/** A result must be readable from the committed transcript before discarding its encrypted standby copy. */
internal object ResearchChatDelivery {
    suspend fun publish(context: Context, sessions: List<ChatSession>, sessionId: String, sender: SendPlan.Plan,
                        assistant: ChatMessage, privateTurn: Boolean): Boolean {
        val checkpoint = sender.takeIf { it.attachment == null && !ActionPolicy.ownerForbidsPersistence(it.prompt) }
            ?.let { ResearchCheckpoint.forTurn(context.filesDir, sessionId, it.user.timestamp.toString(), privateTurn) }
        return decide(
            save = { ChatHistoryManager.saveSessions(context, sessions) },
            hasCheckpoint = { checkpoint?.hasSaved() == true },
            readBack = { ChatHistoryManager.loadSessions(context).any { it.id == sessionId && it.messages.any { msg -> msg == assistant } } },
            retire = { checkpoint?.markDelivered() }
        )
    }

    internal suspend fun decide(save: () -> Boolean, hasCheckpoint: () -> Boolean, readBack: () -> Boolean,
                                retire: suspend () -> Unit): Boolean {
        val saved = save()
        if (!hasCheckpoint()) return true // ordinary chats retain their existing storage behavior
        if (!saved || !readBack()) return false
        retire()
        return true
    }
}
