package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatBranches
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.json.JSONArray
import org.json.JSONObject

/** Pure: what a backup says, without where it goes or what opens it ([MemoryBackup] keeps those). */
internal object BackupContent {
    fun build(facts: JSONArray, summaries: JSONObject, sessions: List<ChatSession>, now: Long = System.currentTimeMillis()): JSONObject =
        JSONObject().put("format", "eagle-memory").put("version", 1).put("exported", now)
            .put("facts", portableFacts(facts)).put("summaries", BackupSecretValues.objectCopy(summaries))
            .put("sessions", JSONArray(ChatHistoryManager.serialize(masked(sessions))))

    /** A legacy credential-slot fact is omitted from portable copies, not removed from the local owner store. */
    private fun portableFacts(facts: JSONArray): JSONArray = JSONArray().apply {
        val clean = BackupSecretValues.array(facts)
        for (i in 0 until clean.length()) {
            val slot = facts.optJSONObject(i)?.optString("slot").orEmpty()
            if (!FactStore.isCredentialSlot(slot)) put(clean.get(i))
        }
    }

    /** Passwords, codes and card numbers typed in a chat never leave the app in the backup. */
    fun masked(sessions: List<ChatSession>): List<ChatSession> = sessions.map { s ->
        s.copy(title = BackupSecretValues.text(s.title), project = BackupSecretValues.text(s.project), messages = s.messages.map(::portableMessage),
            branches = s.branches.map { it.copy(messages = it.messages.map(::portableMessage)) })
    }

    internal fun portableMessage(m: ChatMessage): ChatMessage =
        m.copy(content = BackupSecretValues.text(m.content), rawReply = m.rawReply?.let(BackupSecretValues::text),
            verification = m.verification?.let(BackupSecretValues::verification),
            unverifiedLabel = m.unverifiedLabel?.let(BackupSecretValues::text),
            outputs = m.outputs.map(BackupSecretValues::text),
            // A phone-local file cannot be restored on another installation.
            attachment = null, moreAttachments = emptyList())

    fun markdown(facts: List<FactStore.Fact>, sessions: List<ChatSession>): String = buildString {
        appendLine("# Eagle — الذاكرة / Memory\n")
        appendLine("## بطاقة التعريف / Profile")
        facts.filter { it.kind == FactStore.Kind.PROFILE && !it.trashed && !FactStore.isCredentialSlot(it.slot) }.forEach { appendLine("- ${BackupSecretValues.text(it.text)}") }
        appendLine("\n## ما يتذكره / Facts")
        facts.filter { it.kind == FactStore.Kind.FACT && !it.trashed && !FactStore.isCredentialSlot(it.slot) }.forEach { f ->
            appendLine("- ${BackupSecretValues.text(f.text)}" + if (f.history.isEmpty()) "" else "  (سابقاً: " + f.history.joinToString(" ← ") { BackupSecretValues.text(it.text) } + ")")
        }
        appendLine("\n## المحادثات / Conversations (${sessions.size})")
        masked(sessions).forEach { s ->
            appendLine("\n### ${s.title}")
            s.messages.forEach { m -> appendLine((if (m.role == "user") "**أنت:** " else "**Eagle:** ") + m.content.replace("\n", " ")) }
        }
    }

    private fun identity(m: ChatMessage) = portableMessage(m)

    /** Joins two histories: no conversation and no message is dropped from either side. */
    fun mergeSessions(mine: List<ChatSession>, incoming: List<ChatSession>): List<ChatSession> {
        val byId = mine.associateBy { it.id }.toMutableMap()
        incoming.forEach { other ->
            val own = byId[other.id]
            byId[other.id] = if (own == null) other else {
                // What he left behind by editing stays a version of its own; it never slips back between the messages.
                val aside = own.branches.flatMap { b -> b.messages.map(::identity) }.groupingBy { it }.eachCount().toMutableMap()
                val existing = own.messages.groupingBy(::identity).eachCount().toMutableMap()
                val additions = other.messages.filter { message ->
                    val key = identity(message)
                    val saved = existing[key] ?: 0
                    val archived = aside[key] ?: 0
                    when {
                        saved > 0 -> { existing[key] = saved - 1; false }
                        archived > 0 -> { aside[key] = archived - 1; false }
                        else -> true
                    }
                }
                val messages = (own.messages + additions).sortedBy { it.timestamp }
                own.copy(messages = messages, branches = ChatBranches.join(messages, own.branches, other.branches, ::identity), updatedAt = maxOf(own.updatedAt, other.updatedAt))
            }
        }
        return byId.values.sortedByDescending { it.updatedAt }
    }
}
