package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatTitleTest {
    /** CHT-03: 40 characters instead of 30, and never the middle of a word when there is a space to cut at. */
    @Test fun longTitlesAreCutBetweenWords() {
        assertEquals("x".repeat(40) + "…", ChatHistoryManager.titleFor(listOf(ChatMessage("user", "x".repeat(45)))))
        assertEquals("x".repeat(40), ChatHistoryManager.titleFor(listOf(ChatMessage("user", "x".repeat(40)))))
        assertEquals("ما هي أفضل الجامعات لدراسة الهندسة…", ChatHistoryManager.titleFor(
            listOf(ChatMessage("user", "ما هي أفضل الجامعات لدراسة الهندسة المعمارية في أوروبا؟"))))
    }

    @Test fun aTitleIsTheFirstLineWithoutMarksAndAFileSentAloneGivesItsName() {
        assertEquals("خطة السفر", ChatHistoryManager.titleFor(listOf(ChatMessage("user", "\n## خطة   السفر\n- تذاكر"))))
        assertEquals("-5 degrees tomorrow?", ChatHistoryManager.titleFor(
            listOf(ChatMessage("user", "-5 degrees tomorrow?"))))
        val alone = ChatMessage("user", SendPlan.defaultPrompt("عقد الإيجار.pdf", "fr"), attachment = "عقد الإيجار.pdf")
        assertEquals("عقد الإيجار", ChatHistoryManager.titleFor(listOf(alone)))
        assertEquals("هل هذا العقد عادل؟", ChatHistoryManager.titleFor(
            listOf(alone.copy(content = "هل هذا العقد عادل؟"))))
    }
}
