package org.ecangi.agent.cleanv2

import android.content.Context
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.ActionPolicy
import org.ecangi.agent.iaaa.research.ResearchCheckpoint

/** A result must be readable from the committed transcript before discarding its encrypted standby copy. */
internal object ResearchChatDelivery {
    enum class Outcome { DELIVERED, RESUME, NOT_SAVED }
    suspend fun publish(context: Context, sessions: List<ChatSession>, sessionId: String, sender: SendPlan.Plan,
                        assistant: ChatMessage, privateTurn: Boolean): Outcome {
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
                                retire: suspend () -> Unit): Outcome {
        val saved = safe(save)
        val hasReport = safe(hasCheckpoint)
        if (!saved) return if (hasReport) Outcome.RESUME else Outcome.NOT_SAVED
        if (!hasReport) return Outcome.DELIVERED
        if (!safe(readBack)) return Outcome.RESUME
        try { retire() } catch (e: CancellationException) { throw e } catch (_: Exception) {
            // The verified transcript is already durable. Do not hide it if nonessential cleanup fails.
        }
        return Outcome.DELIVERED
    }

    private fun safe(check: () -> Boolean): Boolean = try { check() }
    catch (e: CancellationException) { throw e } catch (_: Exception) { false }
}
