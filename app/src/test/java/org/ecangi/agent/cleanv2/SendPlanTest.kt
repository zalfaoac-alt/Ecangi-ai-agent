package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.*
import org.junit.Test

class SendPlanTest {
    private val history = listOf(ChatMessage("user", "hi", 1), ChatMessage("assistant", "hello", 2))

    @Test fun freshSendAddsOneBubble() {
        val plan = SendPlan.fresh(history, "  question  ", "a.pdf")!!
        assertEquals("question", plan.prompt)
        assertEquals("a.pdf", plan.attachment)
        assertEquals(3, plan.messages.size)
        assertEquals(history, plan.previous)
        assertNull(SendPlan.fresh(history, "   ", null))
    }

    @Test fun retryReusesTheFailedBubbleWithItsAttachment() {
        val failedBubble = ChatMessage("user", "اقرأ الملف", 3)
        val afterFailure = history + failedBubble
        val plan = SendPlan.retry(afterFailure, SendPlan.Failed(failedBubble, "doc.pdf"))
        assertEquals(afterFailure, plan.messages)
        assertEquals(1, plan.messages.count { it == failedBubble })
        assertEquals("اقرأ الملف", plan.prompt)
        assertEquals("doc.pdf", plan.attachment)
        assertEquals(history, plan.previous)
        assertSame(failedBubble, plan.user)
    }

    @Test fun retryRestoresTheBubbleIfItWasMissing() {
        val failedBubble = ChatMessage("user", "again", 4)
        val plan = SendPlan.retry(history, SendPlan.Failed(failedBubble, null))
        assertEquals(history + failedBubble, plan.messages)
    }

    @Test fun labelsFollowTheOwnersLanguage() {
        assertEquals("لم يُرسل", SendPlan.notSentLabel("اقرأ الملف"))
        assertEquals("Retry", SendPlan.retryLabel("read the file"))
    }
}
