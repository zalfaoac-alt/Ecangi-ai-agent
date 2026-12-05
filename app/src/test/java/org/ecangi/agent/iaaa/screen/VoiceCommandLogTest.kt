package org.ecangi.agent.iaaa.screen

import org.ecangi.agent.cleanv2.ChatSession
import org.junit.Assert.*
import org.junit.Test

class VoiceCommandLogTest {
    @Test fun exchangesGoToOneChatAndNothingElseChanges() {
        val other = ChatSession("a", "A", emptyList(), 1)
        val once = VoiceCommandLog.add(listOf(other), "نسر رتب الصور", "ما بقدر…", 10)
        val twice = VoiceCommandLog.add(once, "افتح الكاميرا", "تم", 20)
        assertEquals(2, twice.size)
        assertEquals(4, twice.first { it.id == VoiceCommandLog.SESSION_ID }.messages.size)
        assertEquals(other, twice.first { it.id == "a" })
    }

    @Test fun longAnswersStayLonger() {
        assertEquals(12_000L, VoiceCommandLog.showMillis(""))
        assertEquals(30_000L, VoiceCommandLog.showMillis("x".repeat(2000)))
    }

    @Test fun recentContextOnlyWhenFresh() {
        val s = VoiceCommandLog.add(emptyList(), "نسر شو الطقس", "مشمس", 0)
        assertEquals(2, VoiceCommandLog.recent(s, now = 60_000).size)
        assertTrue(VoiceCommandLog.recent(s, now = 11 * 60_000L).isEmpty())
    }

    @Test fun newVoiceCommandsNeverResumeAnArchivedConversation() {
        val recorded = VoiceCommandLog.add(emptyList(), "old command", "old reply", 10)
        val archived = recorded.single().copy(trashed = true)
        assertTrue(VoiceCommandLog.recent(listOf(archived), now = 20).isEmpty())
        val next = VoiceCommandLog.add(listOf(archived), "new command", "new reply", 20)
        assertEquals(archived, next.single { it.id == archived.id })
        assertEquals(listOf("new command", "new reply"), VoiceCommandLog.recent(next, now = 21).map { it.content })
        val finalLog = VoiceCommandLog.add(next, "next command", "next reply", 30)
        assertEquals(2, finalLog.size)
        assertEquals(4, finalLog.single { !it.trashed }.messages.size)
    }
}
