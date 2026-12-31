package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.StrictJson
import org.ecangi.agent.iaaa.ToolExecutionRecord

/**
 * A research asked for in a chat ends in that chat: its report is written there once, under the reply that announced
 * it, so he finds it where he asked and can go on from it. The background tasks list keeps its own copy.
 */
internal object ResearchReports {
    /** The research this reply started, from the scheduling receipt, never from the model's words. */
    fun started(records: List<ToolExecutionRecord>): String? =
        records.firstOrNull { it.name == "background_research" && it.success }
            ?.let { StrictJson.objectOrNull(it.output)?.opt("taskId") as? String }

    /** The same list when nothing is new. A chat he deleted, or a reply he edited away, gets no report. */
    fun into(sessions: List<ChatSession>, tasks: List<BackgroundTaskStore.Task>, now: Long): List<ChatSession> {
        val ready = tasks.filter { it.report != null }.associateBy { it.id }
        if (ready.isEmpty()) return sessions
        var changed = false
        val next = sessions.map { session ->
            val waiting = session.messages.mapNotNull { it.research }.groupingBy { it }.eachCount()
                .filterValues { it == 1 }.keys.mapNotNull { ready[it] }
            if (waiting.isEmpty()) session else {
                changed = true
                session.copy(messages = session.messages + waiting.mapIndexed { i, task -> message(task, now + i) },
                    updatedAt = now)
            }
        }
        return if (changed) next.sortedByDescending { it.updatedAt } else sessions
    }

    private fun message(task: BackgroundTaskStore.Task, at: Long): ChatMessage {
        val report = checkNotNull(task.report)
        return ChatMessage("assistant", report.answer, at, verification = report.verification, research = task.id)
    }
}
