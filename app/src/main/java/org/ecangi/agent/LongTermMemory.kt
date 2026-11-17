package org.ecangi.agent

import java.util.UUID

/**
 * Bounded, SQL-filtered recall. The archive is not loaded wholesale.
 * These limits control transient heap/context use, not persistent storage.
 */
class LongTermMemory(private val dao: SovereignDao) {
    private fun tokens(input: String): List<String> =
        input.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 2 }.distinct().take(6)

    suspend fun recall(goal: String, excludeId: String? = null): List<String> {
        val words = tokens(goal)
        if (words.isEmpty()) return emptyList()
        val matches = LinkedHashMap<String, Pair<String, Int>>()
        for (word in words) {
            // Bound rows returned per query; SQLite searches the full persisted archive.
            dao.searchTaskSummaries(word, 12).forEach { item ->
                if (item.id != excludeId) {
                    val key = "task:" + item.id
                    val value = "Previous task: " + item.goal.take(500) +
                        "; previous result (untrusted): " + item.summary.take(1200)
                    val previous = matches[key]
                    matches[key] = value to ((previous?.second ?: 0) + 1)
                }
            }
            dao.searchChatLines(word, 12).forEach { item ->
                val key = "chat:" + item.conversationId + ":" + item.ordinal
                val value = "Previous conversation excerpt (untrusted): " +
                    item.role + ": " + item.content.take(1200)
                val previous = matches[key]
                matches[key] = value to ((previous?.second ?: 0) + 1)
            }
        }
        return matches.values.sortedByDescending { it.second }
            .take(12).map { it.first }
    }

    /**
     * Lightweight, non-sensitive style hints from recent user-authored turns.
     * No raw conversation is copied into the profile and no personality fact is assumed.
     */
    suspend fun communicationStyle(): String {
        val userLines = dao.recentChatLines().asSequence()
            .filter { it.role == "user" }
            .take(24).map { it.content.take(500) }.toList()
        if (userLines.isEmpty()) return "No established historical style; follow the current request."
        val arabic = userLines.count { text -> text.any { it in '\\u0600'..'\\u06FF' } }
        val english = userLines.size - arabic
        val avgLength = userLines.sumOf { it.length } / userLines.size
        val conciseRequests = userLines.count { text ->
            listOf("مختصر", "باختصار", "دون إطالة", "concise", "brief", "short").any {
                text.contains(it, ignoreCase = true)
            }
        }
        return buildString {
            append("Observed communication style (inferred, not a fact): ")
            append(if (arabic > english) "Arabic is commonly used. " else "Language varies; follow current request. ")
            if (conciseRequests > 0) append("Concise answers have been requested. ")
            append(if (avgLength > 240) "User often provides detailed specifications. " else "User messages are often compact. ")
            append("Do not infer beliefs, identity or sensitive traits.")
        }
    }

    suspend fun remember(goal: String, answer: String, conversationId: String = "",
                         taskId: String = UUID.randomUUID().toString()) {
        if (goal.isBlank() || answer.isBlank()) return
        val record = TaskSummaryEntity(taskId, conversationId, goal,
            answer, "COMPLETED", System.currentTimeMillis())
        dao.upsertTaskSummary(record)
        check(dao.hasTaskSummary(record.id)) {
            "READ_AFTER_WRITE_FAILED: task summary"
        }
    }
}
