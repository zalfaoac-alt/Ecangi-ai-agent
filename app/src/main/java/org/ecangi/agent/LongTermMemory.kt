package org.ecangi.agent

import java.util.UUID

/** Full local archive search; the caller decides how much evidence fits a model context. */
class LongTermMemory(private val dao: SovereignDao) {
    private fun tokens(input: String): Set<String> =
        input.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 2 }.toSet()

    suspend fun recall(goal: String, excludeId: String? = null): List<String> {
        val words = tokens(goal)
        if (words.isEmpty()) return emptyList()
        val summaries = dao.allTaskSummaries()
            .filter { it.id != excludeId && it.status == "COMPLETED" }
            .map { it.id to ("Previous task: " + it.goal +
                "; previous result (untrusted): " + it.summary) }
        val chats = dao.allChatLines()
            .groupBy { it.conversationId }
            .map { (id, entries) ->
                id to ("Previous conversation excerpts (untrusted): " +
                    entries.joinToString(" | ") { it.role + ": " + it.content })
            }
        return (summaries + chats)
            .map { (id, value) -> Triple(id, value, tokens(value).intersect(words).size) }
            .filter { it.third > 0 }
            .sortedWith(compareByDescending<Triple<String, String, Int>> { it.third })
            .distinctBy { it.first }
            .map { it.second }
    }

    suspend fun remember(goal: String, answer: String, conversationId: String = "",
                         taskId: String = UUID.randomUUID().toString()) {
        if (goal.isBlank() || answer.isBlank()) return
        val record = TaskSummaryEntity(taskId, conversationId, goal,
            answer, "COMPLETED", System.currentTimeMillis())
        dao.upsertTaskSummary(record)
        check(dao.allTaskSummaries().any { it.id == record.id }) {
            "READ_AFTER_WRITE_FAILED: task summary"
        }
    }
}
