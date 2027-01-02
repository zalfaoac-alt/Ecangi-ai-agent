package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.StrictJson
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.progress.WorkLog
import org.ecangi.agent.iaaa.progress.WorkOrders

/**
 * A research asked for in a chat ends in that chat: its report is written there once, under the reply that announced
 * it, so he finds it where he asked and can go on from it. The background tasks list keeps its own copy.
 */
internal object ResearchReports {
    /** The research this reply started, from the scheduling receipt, never from the model's words. */
    fun started(records: List<ToolExecutionRecord>): String? =
        records.firstOrNull { it.name == "background_research" && it.success }
            ?.let { StrictJson.objectOrNull(it.output)?.opt("taskId") as? String }

    /** The latest word of each running research he asked for in a chat; read away from the screen's thread. */
    fun news(context: android.content.Context, tasks: List<BackgroundTaskStore.Task>): Map<String, WorkLog.Said> =
        tasks.filter { it.research != null && WorkOrders.running(it) }
            .mapNotNull { task -> WorkLog.of(context, task.id).state().said?.let { task.id to it } }.toMap()

    /**
     * Where the work has got to, in the chat it was asked in: one message for each research, at the end, renewed each
     * time he is told. Nothing once its report is there.
     */
    fun told(sessions: List<ChatSession>, news: Map<String, WorkLog.Said>): List<ChatSession> {
        if (news.isEmpty()) return sessions
        var changed = false
        val next = sessions.map { session ->
            val fresh = session.messages.mapNotNull { it.research }.groupingBy { it }.eachCount().filterValues {
                it == 1 }.keys
                .mapNotNull { id -> news[id]?.let { id to it } }
                .filter { (id, said) -> session.messages.none { it.progress == id && it.timestamp >= said.at } }
            if (fresh.isEmpty()) session else {
                changed = true
                val ids = fresh.map { it.first }.toSet()
                session.copy(messages = session.messages.filterNot { it.progress in ids } +
                    fresh.map { (id, said) -> ChatMessage("assistant", said.text, said.at, progress = id) },
                    updatedAt = maxOf(session.updatedAt, fresh.maxOf { it.second.at }))
            }
        }
        return if (changed) next.sortedByDescending { it.updatedAt } else sessions
    }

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
                val ended = waiting.map { it.id }.toSet()
                session.copy(messages = session.messages.filterNot { it.progress in ended } +
                    waiting.mapIndexed { i, task -> message(task, now + i) },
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
