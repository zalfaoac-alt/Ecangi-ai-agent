package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.*
import org.junit.Test

class ChatThreadNavigationTest {
    @Test fun repeatedUserQuestionsHaveIndependentAnchorsAndAssistantTextIsExcluded() {
        val same = ChatMessage("user", "أيّ سؤال؟", 42L)
        val rows = listOf(ChatMessage("assistant", "هل هذا رد؟", 42L), same, same,
            ChatMessage("user", "", 43L, attachment = "synthetic.pdf"))
        assertEquals(listOf(1, 2, 3), chatQuestionAnchors(rows).map { it.index })
        assertEquals(listOf(1, 2, 3), chatQuestionAnchors(rows).map { it.number })
        assertEquals(listOf("أيّ سؤال؟", "أيّ سؤال؟", ""), chatQuestionAnchors(rows).map { it.preview })
        assertEquals(rows.size, chatTimelineKeys(rows).toSet().size)
    }

    @Test fun aReplyInsertedAboveAnOldQuestionDoesNotChangeThatQuestionsKey() {
        val first = ChatMessage("user", "First", 1L)
        val later = ChatMessage("user", "Later", 2L)
        val before = listOf(first, later)
        val after = listOf(first, ChatMessage("assistant", "Recovered", 5L), later)
        assertEquals(chatTimelineKeys(before)[1], chatTimelineKeys(after)[2])
        assertEquals(2, chatQuestionAnchors(after).last().index)
        assertEquals(2, chatQuestionAnchors(after).last().number)
    }

    @Test fun questionPreviewCompactsWhitespaceAndDoesNotSplitAnEmoji() {
        assertEquals("أ ب ت", chatQuestionAnchors(listOf(ChatMessage("user", "  أ\nب\t ت "))).single().preview)
        val prefix = "ب".repeat(87)
        val preview = chatQuestionAnchors(listOf(ChatMessage("user", prefix + "🙂 إضافي"))).single().preview
        assertEquals(prefix + "…", preview)
        assertTrue(chatQuestionAnchors(emptyList()).isEmpty())
    }
}
