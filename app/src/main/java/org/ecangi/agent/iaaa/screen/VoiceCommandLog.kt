package org.ecangi.agent.iaaa.screen

import android.content.Context
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage

/**
 * Every spoken command from the floating microphone and Eagle's full answer are kept in one chat,
 * «أوامر إيجل الصوتية», so the owner can read an answer the small card had to cut.
 */
object VoiceCommandLog {
    const val SESSION_ID = "eagle-voice-commands"
    const val TITLE = "أوامر إيجل الصوتية / Voice commands"
    const val NOTE = "\n(الرد كاملاً في محادثة «أوامر إيجل الصوتية»)"

    /** Pure: the sessions after adding one exchange (the chat is created on first use, untrashed if needed). */
    fun add(sessions: List<ChatSession>, command: String, answer: String, now: Long): List<ChatSession> {
        val msgs = listOf(ChatMessage("user", command, now), ChatMessage("assistant", answer, now + 1))
        val old = sessions.firstOrNull { it.id == SESSION_ID }
        val updated = old?.copy(messages = old.messages + msgs, updatedAt = now, trashed = false)
            ?: ChatSession(SESSION_ID, TITLE, msgs, now)
        return listOf(updated) + sessions.filterNot { it.id == SESSION_ID }
    }

    /** The last exchanges of this chat when they are recent (ten minutes), so a follow-up keeps its context. */
    fun recent(sessions: List<ChatSession>, now: Long, keep: Int = 6): List<ChatMessage> =
        sessions.firstOrNull { it.id == SESSION_ID && now - it.updatedAt <= 10 * 60_000L }?.messages?.takeLast(keep).orEmpty()

    fun recent(context: Context): List<ChatMessage> =
        runCatching { recent(ChatHistoryManager.loadSessions(context), System.currentTimeMillis()) }.getOrDefault(emptyList())

    fun save(context: Context, command: String, answer: String) {
        runCatching { ChatHistoryManager.update(context) { add(it, command, answer, System.currentTimeMillis()) } }
    }

    /** Pure: how long the card stays — longer answers stay longer (12 s to 30 s). */
    fun showMillis(text: String): Long = (12_000L + text.length * 40L).coerceAtMost(30_000L)
}
