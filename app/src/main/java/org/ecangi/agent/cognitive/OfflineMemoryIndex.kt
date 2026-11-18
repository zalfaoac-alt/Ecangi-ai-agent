package org.ecangi.agent.cognitive

import org.ecangi.agent.MemoryEntity
import org.ecangi.agent.SovereignDatabase
import org.json.JSONObject
import java.security.MessageDigest

data class OfflineMemoryHit(val category: String, val excerpt: String, val score: Double)

/**
 * Bounded local similarity index inside the existing SQLCipher-backed Room database.
 * Only previously approved facts and explicitly user-selected, processed file excerpts
 * may enter this index. File content remains labelled unverified source material.
 */
class OfflineMemoryIndex(private val db: SovereignDatabase) {
    private val dao get() = db.dao()

    companion object {
        private const val PREFIX = "offline:"
        private const val DOCUMENT = "selected_document_excerpt"
        private const val PUBLIC_WEB = "public_web_excerpt"
    }

    private fun sha256(content: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(content.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private suspend fun indexRecord(record: MemoryEntity): Boolean {
        val payload = when (record.kind) {
            "approved_fact" -> {
                val item = JSONObject(record.content)
                item.getString("key") + ": " + item.getString("value")
            }
            DOCUMENT, PUBLIC_WEB -> record.content
            else -> error("NOT_INDEXABLE_WITHOUT_OWNER_APPROVAL")
        }.take(9000)
        val id = PREFIX + record.id
        val hash = sha256(payload)
        val existing = dao.semanticVector(id)
        if (existing?.model == OfflineTextVector.MODEL &&
            existing.textSha256 == hash) return false
        val vector = OfflineTextVector.embed(payload)
        val encoded = SemanticMath.encode(vector)
        dao.upsertSemanticVector(SemanticMemoryVector(id, OfflineTextVector.MODEL,
            OfflineTextVector.DIMENSIONS, encoded, hash, System.currentTimeMillis()))
        val readback = dao.semanticVector(id) ?: error("LOCAL_VECTOR_NOT_PERSISTED")
        check(readback.model == OfflineTextVector.MODEL &&
            readback.textSha256 == hash && readback.vector.contentEquals(encoded)) {
            "LOCAL_VECTOR_READBACK_FAILED"
        }
        return true
    }

    /** No external API call or charge. Refresh only user-approved durable facts. */
    suspend fun refreshApprovedFacts(limit: Int = 24): Int {
        require(limit in 1..24)
        var updated = 0
        for (fact in CognitiveFactRepository(db).recentlyApproved(limit)) {
            val record = dao.memory(CognitiveFactPolicy.recordId(fact.key)) ?: continue
            if (record.kind == "approved_fact" && indexRecord(record)) updated++
        }
        return updated
    }

    /**
     * The owner has explicitly selected and sent the source file. An excerpt is
     * preserved locally, not asserted to be a verified fact. No raw content URI is stored.
     */
    suspend fun indexSelectedExcerpt(sourceToken: String, excerpt: String): Boolean {
        require(sourceToken.isNotBlank() && sourceToken.length <= 4096)
        require(excerpt.length in 2..12000)
        require(!excerpt.startsWith("METADATA_ONLY") &&
            !excerpt.startsWith("FILE_NOT_PROCESSED")) { "UNREAD_DOCUMENT_NOT_INDEXED" }
        val id = "owner-selected-doc:" + sha256(sourceToken)
        val record = MemoryEntity(id, DOCUMENT, excerpt.take(9000),
            "explicit_attachment_send", System.currentTimeMillis())
        dao.upsertMemory(record)
        check(dao.memory(id)?.content == record.content) { "LOCAL_DOCUMENT_NOT_PERSISTED" }
        indexRecord(record)
        return true
    }

    /** Store only text actually fetched from a user-requested public webpage. */
    suspend fun indexPublicWebExcerpt(url: String, title: String, text: String): Boolean {
        require(url.startsWith("https://") && url.length <= 1800)
        require(text.length in 10..5000)
        val record = MemoryEntity("public-web:" + sha256(url), PUBLIC_WEB,
            ("UNVERIFIED_PUBLIC_WEB_SOURCE\nURL: " + url +
                "\nTITLE: " + title.take(250) + "\nFETCHED_TEXT: " + text)
                .take(9000), "public_web_fetch", System.currentTimeMillis())
        dao.upsertMemory(record)
        check(dao.memory(record.id)?.content == record.content) {
            "PUBLIC_WEB_MEMORY_READBACK_FAILED"
        }
        indexRecord(record)
        return true
    }

    /** Approximate lexical retrieval; never return it as verified semantics or facts. */
    suspend fun recall(query: String, limit: Int = 6): List<OfflineMemoryHit> {
        require(limit in 1..12)
        if (query.isBlank()) return emptyList()
        val probe = OfflineTextVector.embed(query.take(12000))
        val hits = mutableListOf<OfflineMemoryHit>()
        for (row in dao.recentSemanticVectors(256)) {
            if (!row.key.startsWith(PREFIX) || row.model != OfflineTextVector.MODEL ||
                row.dimensions != OfflineTextVector.DIMENSIONS) continue
            val record = dao.memory(row.key.removePrefix(PREFIX)) ?: continue
            if (record.kind != "approved_fact" && record.kind != DOCUMENT && record.kind != PUBLIC_WEB) continue
            val excerpt = try {
                if (record.kind == "approved_fact") {
                    val fact = JSONObject(record.content)
                    fact.getString("key") + ": " + fact.getString("value")
                } else record.content
            } catch (_: Exception) { continue }
            if (sha256(excerpt.take(9000)) != row.textSha256) continue
            val score = try {
                SemanticMath.cosine(probe, SemanticMath.decode(row.vector, row.dimensions))
            } catch (_: Exception) { continue }
            if (score < 0.12) continue
            hits += OfflineMemoryHit(
                when (record.kind) {
                    "approved_fact" -> "OWNER_APPROVED_FACT"
                    PUBLIC_WEB -> "UNVERIFIED_PUBLIC_WEB"
                    else -> "UNVERIFIED_SELECTED_FILE"
                },
                excerpt.take(1000), score)
        }
        return hits.sortedByDescending { it.score }.take(limit)
    }
}
