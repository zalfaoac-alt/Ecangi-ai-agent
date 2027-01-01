package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import org.json.JSONObject
import org.json.JSONArray
import org.ecangi.agent.cleanv2.components.ChatMessage
import java.security.MessageDigest

/** Check both sides of the restore without using the merge implementation as its own oracle. */
internal object ConversationRestoreProof {
    data class Counts(val restored: Int, val preserved: Int, val sessionsMissing: Int, val messagesMissing: Int)
    private fun h(vararg parts: Any?): String {
        val digest = MessageDigest.getInstance("SHA-256")
        parts.forEach { part ->
            val bytes = part.toString().toByteArray(Charsets.UTF_8)
            digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
            digest.update(bytes)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    private fun metadata(s: ChatSession) = h(s.title, s.project, s.trashed, s.trashRevision, s.pinned, s.archived)
    private fun legacyKeys(s: ChatSession) = s.everyMessage.map { h(s.id, it.timestamp, it.role, it.content) }
    private fun keys(s: ChatSession) = s.everyMessage.map { h(s.id, messageDetails(BackupContent.portableMessage(it))) }

    private fun messageDetails(m: ChatMessage): String = JSONArray().apply {
        listOf(m.timestamp, m.role, m.content, m.verification, m.rawReply, m.unverifiedLabel,
            m.attachment, JSONArray(m.moreAttachments), JSONArray(m.outputs), m.localConnectorResult, m.achievedLevel)
            .forEach { put(it ?: JSONObject.NULL) }
    }.toString()
    private fun detailKeys(s: ChatSession): List<String> =
        s.messages.map { h(s.id, "live", messageDetails(it)) } +
            s.branches.flatMap { branch -> branch.messages.map { h(s.id, "branch", branch.after, messageDetails(it)) } }

    fun capture(o: JSONObject, sessions: List<ChatSession>) {
        o.put("messageIdentityVersion", 2)
        o.put("sessions", JSONObject().apply { sessions.forEach { put(it.id, h(it.title)) } })
        o.put("sessionMeta", JSONObject().apply { sessions.forEach { put(it.id, metadata(it)) } })
        o.put("messageDetails", JSONObject().apply {
            sessions.flatMap(::detailKeys).groupingBy { it }.eachCount().forEach { (k, count) -> put(k, count) }
        })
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
        val identity: (ChatSession) -> List<String> = if (baseline.optInt("messageIdentityVersion", 1) == 2 || oldMessages.length() == 0)
            ::keys else ::legacyKeys
        val current = final.flatMap(identity).groupingBy { it }.eachCount()
        val incomingCounts = incoming.flatMap(identity).groupingBy { it }.eachCount()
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
        val localDetails = baseline.optJSONObject("messageDetails")
        val actualDetails = final.flatMap(::detailKeys).groupingBy { it }.eachCount()
        val beforeCount = oldMessages.keys().asSequence().sumOf { oldMessages.optString(it).toIntOrNull()?.coerceAtLeast(1) ?: 1 }
        val detailCount = localDetails?.keys()?.asSequence()?.sumOf { k ->
            (localDetails.opt(k) as? Int)?.coerceAtLeast(0) ?: 0
        }
        val localDetailMissing = if (localDetails == null || detailCount != beforeCount) if (beforeCount == 0) 0 else beforeCount
        else localDetails.keys().asSequence().sumOf { k ->
            val n = localDetails.opt(k)
            if (n !is Int || n <= 0) 1 else (n - (actualDetails[k] ?: 0)).coerceAtLeast(0)
        }
        val newDetailMissing = incoming.filter { !oldSessions.has(it.id) }.flatMap(::detailKeys)
            .groupingBy { it }.eachCount().entries.sumOf { (k, count) -> (count - (actualDetails[k] ?: 0)).coerceAtLeast(0) }
        // Even an older recovery journal's text-only keys cannot certify missing portable incoming metadata.
        val portableActual = final.flatMap(::keys).groupingBy { it }.eachCount()
        val portableMissing = incoming.flatMap(::keys).groupingBy { it }.eachCount().entries.sumOf { (key, count) ->
            (count - (portableActual[key] ?: 0)).coerceAtLeast(0)
        }
        return Counts(restored, preserved, badSessions, maxOf(missing, localDetailMissing + newDetailMissing, portableMissing))
    }
}
