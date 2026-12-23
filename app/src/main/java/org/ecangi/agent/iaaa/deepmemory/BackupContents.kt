package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession

/** What a copy says and how two histories are joined; pure. Moved as it was out of [MemoryBackup], which calls it. */
internal object BackupContents {
    /** Passwords, codes and card numbers typed in a chat never leave the app in the backup. */
    fun masked(sessions: List<ChatSession>): List<ChatSession> = sessions.map { s ->
        s.copy(title = BackupSecretValues.text(s.title), messages = s.messages.map { m ->
            m.copy(content = BackupSecretValues.text(m.content), rawReply = m.rawReply?.let(BackupSecretValues::text),
                verification = m.verification?.let(BackupSecretValues::verification),
                unverifiedLabel = m.unverifiedLabel?.let(BackupSecretValues::text),
                attachment = null) // a phone-local URI or file path cannot be restored on another installation
        })
    }

    fun markdown(facts: List<FactStore.Fact>, sessions: List<ChatSession>): String = buildString {
        appendLine("# Eagle — الذاكرة / Memory\n")
        appendLine("## بطاقة التعريف / Profile")
        facts.filter { it.kind == FactStore.Kind.PROFILE && !it.trashed }.forEach { appendLine("- ${BackupSecretValues.text(it.text)}") }
        appendLine("\n## ما يتذكره / Facts")
        facts.filter { it.kind == FactStore.Kind.FACT && !it.trashed }.forEach { f ->
            appendLine("- ${BackupSecretValues.text(f.text)}" + if (f.history.isEmpty()) "" else "  (سابقاً: " + f.history.joinToString(" ← ") { BackupSecretValues.text(it.text) } + ")")
        }
        appendLine("\n## المحادثات / Conversations (${sessions.size})")
        masked(sessions).forEach { s ->
            appendLine("\n### ${s.title}")
            s.messages.forEach { m -> appendLine((if (m.role == "user") "**أنت:** " else "**Eagle:** ") + m.content.replace("\n", " ")) }
        }
    }

    /** Joins two histories: no conversation and no message is dropped from either side. */
    fun mergeSessions(mine: List<ChatSession>, incoming: List<ChatSession>): List<ChatSession> {
        val byId = mine.associateBy { it.id }.toMutableMap()
        incoming.forEach { other ->
            val own = byId[other.id]
            byId[other.id] = if (own == null) other else {
                val messages = (own.messages + other.messages).distinctBy { Triple(it.timestamp, it.role, it.content) }.sortedBy { it.timestamp }
                own.copy(messages = messages, updatedAt = maxOf(own.updatedAt, other.updatedAt))
            }
        }
        return byId.values.sortedByDescending { it.updatedAt }
    }
}
