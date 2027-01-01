package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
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

    @Test fun interruptedUserBubblePreservesIdentityAndAttachmentWithoutReplay() {
        val q = ChatMessage("user", "read document", 3, attachment = "doc.pdf")
        val saved = history + q
        val failed = SendPlan.interrupted(saved)!!
        assertTrue(failed.interrupted)
        assertSame(q, failed.message)
        assertEquals("doc.pdf", failed.attachment)
        assertEquals(saved, SendPlan.retry(saved, failed).messages)
        assertNull(SendPlan.interrupted(history))
        assertNull(SendPlan.interrupted(emptyList()))
    }

    @Test fun interruptedStatusNeverClaimsTheRequestWasNotSent() {
        assertEquals("Request interrupted", SendPlan.interruptedLabel("read document"))
        assertEquals("لم يكتمل الطلب", SendPlan.interruptedLabel("اقرأ الملف"))
        assertTrue(SendPlan.interruptedNotice("read document").contains("Check any earlier action"))
    }

    @Test fun labelsFollowTheOwnersLanguage() {
        assertEquals("لم يُرسل", SendPlan.notSentLabel("اقرأ الملف"))
        assertEquals("Retry", SendPlan.retryLabel("read the file"))
    }

    @Test fun anAttachmentAloneCanBeSentAndKeepsItsPicture() {
        val plan = SendPlan.fresh(emptyList(), "  ", "photo.jpg")!!
        assertEquals(SendPlan.defaultPrompt("photo.jpg"), plan.prompt)
        assertEquals("photo.jpg", plan.user.attachment)
        assertEquals(null, SendPlan.fresh(emptyList(), " ", null))
    }

    @Test fun answerAgainResendsTheLastQuestionAndKeepsTheOldAnswer() {
        val q = org.ecangi.agent.cleanv2.components.ChatMessage("user", "سؤال", 1, attachment = "cv.pdf")
        val a = org.ecangi.agent.cleanv2.components.ChatMessage("assistant", "جواب", 2)
        val f = SendPlan.regenerate(listOf(q, a))!!
        assertEquals(q, f.message); assertEquals("cv.pdf", f.attachment)
        val plan = SendPlan.retry(listOf(q, a), f)
        assertEquals(listOf(q, a), plan.messages)
        assertEquals(null, SendPlan.regenerate(listOf(q)))
    }

    @Test fun theDefaultRequestFollowsThePhoneLanguage() {
        assertEquals("حلّل الصورة", SendPlan.defaultPrompt("a.jpg", "ar"))
        assertEquals("Analyse the image", SendPlan.defaultPrompt("a.jpg", "en"))
        assertEquals("Lis le fichier et résume-le", SendPlan.defaultPrompt("cv.pdf", "fr"))
    }
}
