package org.ecangi.agent

import android.content.Context
import java.nio.charset.StandardCharsets
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * Room memory layer. Existing ConversationStore JSON remains intact for safe rollback.
 * Called on the task worker thread; Room main-thread queries are never enabled.
 */
class LocalMemoryRepository(context: Context) {
    private val database = IgnacioMemoryDatabase.get(context)

    /** Idempotently imports an existing conversation; preserves all original JSON records. */
    fun syncConversation(conversationId: String, lines: List<ChatLine>) {
        require(conversationId.matches(Regex("[a-f0-9-]{36}")))
        val now = System.currentTimeMillis()
        val records = lines.mapIndexed { position, line ->
            require(line.role == "user" || line.role == "assistant")
            val identity = UUID.nameUUIDFromBytes(
                "$conversationId:$position".toByteArray(StandardCharsets.UTF_8)).toString()
            MemoryMessageEntity(identity, conversationId, position, line.role, line.content, now + position)
        }
        database.messages().insertAll(records)
        check(database.messages().count(conversationId) >= records.size) {
            "Room conversation migration incomplete"
        }
    }

    /** Recent messages plus relevant older turns, bounded for Groq request size. */
    fun context(conversationId: String, question: String): List<ChatLine> {
        val messages = database.messages().all(conversationId)
        if (messages.isEmpty()) return emptyList()
        val recent = messages.takeLast(14)
        val older = messages.dropLast(recent.size)
        val terms = Regex("[\\p{L}\\p{N}]{3,}").findAll(question.lowercase())
            .map { it.value }.filterNot { it in setOf("what", "this", "that", "with", "from", "كيف", "ماذا", "الذي") }
            .toSet()
        val relevant = if (terms.isEmpty()) emptyList() else older
            .map { message ->
                val text = message.content.lowercase()
                message to terms.count { text.contains(it) }
            }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<MemoryMessageEntity, Int>> { it.second }
                .thenByDescending { it.first.position })
            .take(6).map { it.first }
        val selected = (relevant + recent).distinctBy { it.id }.sortedBy { it.position }
        var budget = 16000
        val retained = mutableListOf<ChatLine>()
        for (message in selected.asReversed()) {
            if (budget <= 0) break
            val text = message.content.takeLast(minOf(1400, budget))
            budget -= text.length
            retained.add(ChatLine(message.role, text))
        }
        return retained.asReversed()
    }

    fun recordResearch(conversationId: String, query: String, resultJson: String) {
        require(conversationId.matches(Regex("[a-f0-9-]{36}")))
        val record = ResearchResultEntity(UUID.randomUUID().toString(), conversationId,
            query.take(300), resultJson.take(12000), System.currentTimeMillis())
        database.research().insert(record)
    }

    /** Previously fetched material is context, never proof that a current search ran. */
    fun recentResearchContext(conversationId: String): String {
        val items = database.research().recent(conversationId, 3)
        if (items.isEmpty()) return ""
        val payload = JSONArray()
        items.forEach { item ->
            payload.put(JSONObject().put("query", item.query)
                .put("retrievedAtEpochMs", item.createdAt)
                .put("results", runCatching { JSONArray(item.resultsJson) }.getOrElse { JSONArray() }))
        }
        return payload.toString().take(5000)
    }
}
