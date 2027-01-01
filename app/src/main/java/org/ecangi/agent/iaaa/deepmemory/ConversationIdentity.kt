package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import java.security.MessageDigest

/** Local derived-memory identity. Text and metadata are bound to their actual conversation, never just its clock. */
internal object ConversationIdentity {
    data class Match(val session: ChatSession, val messages: List<ChatMessage>)
    private fun digest(parts: Sequence<String>): String {
        val hash = MessageDigest.getInstance("SHA-256")
        parts.forEach { value ->
            val bytes = value.toByteArray(Charsets.UTF_8)
            hash.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
            hash.update(bytes)
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }
    private fun message(m: ChatMessage) =
        digest(sequenceOf(m.timestamp.toString(), m.role, m.content, m.localConnectorResult.toString()))

    fun sessionPrefix(id: String) = "s2:${digest(sequenceOf(id))}:"
    fun sessionKey(session: ChatSession) = sessionPrefix(session.id) + digest(sequenceOf(session.project))
    fun windowKey(previous: List<ChatMessage>) = "w2:" + message(previous.first())
    fun fingerprint(messages: List<ChatMessage>, covered: Int): String? =
        if (covered !in 1..messages.size) null else digest(messages.asSequence().take(covered).map(::message))
    fun verified(row: org.json.JSONObject, messages: List<ChatMessage>): Boolean {
        val count = when (val raw = row.opt("covered")) {
            is Int -> raw
            is Long -> raw.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt() ?: return false
            else -> return false
        }
        val digest = row.opt("prefix") as? String ?: return false
        return fingerprint(messages, count) == digest
    }

    /** Require a unique matching prefix across all allowed sessions; ambiguity never selects a different chat. */
    fun match(sessions: List<ChatSession>, previous: List<ChatMessage>, recent: Int): Match? {
        if (previous.isEmpty()) return null
        val window = previous.map(::message)
        var found: Match? = null
        for (session in sessions.filterNot { it.trashed }) {
            val identities = session.messages.map(::message)
            for (end in identities.indices.filter { identities[it] == window.last() }) {
                val upTo = identities.take(end + 1)
                val near = window.indices.firstOrNull { upTo.takeLast(window.size - it) == window.drop(it) } ?: continue
                val older = window.take(near)
                val trusted = window.size - near >= minOf(recent, window.size) &&
                    upTo.dropLast(window.size - near).filter { it in older.toSet() } == older
                if (!trusted) continue
                if (found != null) return null
                found = Match(session, session.messages.take(end + 1))
            }
        }
        return found
    }
}
