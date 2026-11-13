package org.ecangi.agent

import java.util.UUID

/** Bounded, explicit past work; never treat a memory summary as verified evidence. */
class LongTermMemory(private val dao: SovereignDao) {
    private fun tokens(input: String): Set<String> =
        input.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 }.take(32).toSet()

    suspend fun recall(goal: String, excludeId: String? = null): List<String> {
        val words = tokens(goal)
        if (words.isEmpty()) return emptyList()
        val summaries = dao.recentTaskSummaries()
            .filter { it.id != excludeId && it.status == "COMPLETED" }
            .map { it.id to ("Previous task: " + it.goal.take(220) + "; previous result (untrusted): " + it.summary.take(800)) }
        val chats = dao.recentChatLines().asReversed()
            .groupBy { it.conversationId }
            .map { (id, entries) ->
                id to ("Previous conversation excerpts (untrusted): " +
                    entries.takeLast(6).joinToString(" | ") { it.role + ": " + it.content.take(240) })
            }
        return (summaries + chats).map { (id, value) ->
            Triple(id, value, tokens(value).intersect(words).size)
        }.filter { it.third > 0 }.sortedWith(
            compareByDescending<Triple<String, String, Int>> { it.third }
        ).distinctBy { it.first }.take(3).map { it.second }
    }

    suspend fun remember(goal: String, answer: String, conversationId: String = "",
                         taskId: String = UUID.randomUUID().toString()) {
        if (goal.isBlank() || answer.isBlank()) return
        val record = TaskSummaryEntity(taskId, conversationId, goal.take(1000),
            answer.take(1500), "COMPLETED", System.currentTimeMillis())
        dao.upsertTaskSummary(record)
        check(dao.recentTaskSummaries().any { it.id == record.id }) {
            "READ_AFTER_WRITE_FAILED: task summary"
        }
    }
}
