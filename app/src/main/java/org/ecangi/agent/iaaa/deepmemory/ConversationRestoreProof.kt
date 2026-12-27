package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import org.json.JSONObject
import java.security.MessageDigest

/** Check both sides of the restore without using the merge implementation as its own oracle. */
internal object ConversationRestoreProof {
    data class Counts(val restored: Int, val preserved: Int, val sessionsMissing: Int, val messagesMissing: Int)
    private fun h(vararg parts: Any?): String = MessageDigest.getInstance("SHA-256")
        .digest(parts.joinToString("\u0001") { it.toString() }.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    private fun metadata(s: ChatSession) = h(s.title, s.project, s.trashed, s.trashRevision, s.pinned, s.archived)
    private fun keys(s: ChatSession) = s.everyMessage.map { h(s.id, it.timestamp, it.role, it.content) }

    fun capture(o: JSONObject, sessions: List<ChatSession>) {
        o.put("sessions", JSONObject().apply { sessions.forEach { put(it.id, h(it.title)) } })
        o.put("sessionMeta", JSONObject().apply { sessions.forEach { put(it.id, metadata(it)) } })
        o.put("messages", JSONObject().apply {
            sessions.flatMap(::keys).groupingBy { it }.eachCount().forEach { (k, count) -> put(k, count.toString()) }
        })
    }

    fun check(incoming: List<ChatSession>, final: List<ChatSession>, baseline: JSONObject): Counts {
        val oldSessions = baseline.optJSONObject("sessions") ?: JSONObject()
        val oldMeta = baseline.optJSONObject("sessionMeta") ?: JSONObject()
        val oldMessages = baseline.optJSONObject("messages") ?: JSONObject()
        val here = final.associateBy { it.id }
        val expected = incoming.associateBy { it.id }
        val allIds = oldSessions.keys().asSequence().toSet() + expected.keys
        val badSessions = allIds.count { id ->
            val out = here[id]
            val wanted = expected[id]
            when {
                out == null -> true
                oldSessions.has(id) -> h(out.title) != oldSessions.optString(id) ||
                    (!oldMeta.has(id) || metadata(out) != oldMeta.optString(id))
                else -> wanted == null || metadata(out) != metadata(wanted)
            }
        } + (final.size - here.size)
        val current = final.flatMap(::keys).groupingBy { it }.eachCount()
        val incomingCounts = incoming.flatMap(::keys).groupingBy { it }.eachCount()
        var restored = 0
        var preserved = 0
        var missing = 0
        // Overlapping copies represent the same occurrences; require at least the larger multiplicity, not a set.
        val allKeys = oldMessages.keys().asSequence().toSet() + incomingCounts.keys
        for (key in allKeys) {
            val before = oldMessages.optString(key).toIntOrNull()?.coerceAtLeast(0) ?: 0
            val wanted = incomingCounts[key] ?: 0
            val actual = current[key] ?: 0
            missing += (maxOf(before, wanted) - actual).coerceAtLeast(0)
            val matchedBefore = minOf(before, wanted, actual)
            preserved += matchedBefore
            restored += (minOf(wanted, actual) - matchedBefore).coerceAtLeast(0)
        }
        return Counts(restored, preserved, badSessions, missing)
    }
}
