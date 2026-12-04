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
    @Test fun onlySamePersistentUserBubbleSharesResearchIdentityWithItsRetry() {
        val bubble = ChatMessage("user", "synthetic research", 314L)
        val retry = SendPlan.retry(history + bubble, SendPlan.Failed(bubble, null))
        val identity = ResearchTurnIdentity.of("chat-a", retry, privateTurn = false)[ResearchTurnIdentity]
        assertEquals("chat-a", identity?.sessionId)
        assertEquals("314", identity?.turnId)
        assertFalse(identity!!.requireExisting)
        assertTrue(ResearchTurnIdentity.of("chat-a", retry, privateTurn = false, requireExisting = true)[ResearchTurnIdentity]!!.requireExisting)
        assertNull(ResearchTurnIdentity.of("chat-a", retry, privateTurn = true)[ResearchTurnIdentity])
        assertNull(ResearchTurnIdentity.of("", retry, privateTurn = false)[ResearchTurnIdentity])
        assertNull(ResearchTurnIdentity.of("chat-a", retry.copy(attachment = "ignored.pdf"), privateTurn = false)[ResearchTurnIdentity])
        val other = ResearchTurnIdentity.of("chat-b", retry, privateTurn = false)[ResearchTurnIdentity]
        assertNotEquals(identity?.sessionId, other?.sessionId)
    }

    @Test fun researchResumeDoesNotSayTheOriginalRequestWasNotSent() {
        val q = "استئناف البحث"
        assertEquals("استئناف البحث", SendPlan.researchResumeLabel(q))
        assertNotEquals(SendPlan.notSentLabel(q), SendPlan.researchPausedLabel(q))
    }

    @Test fun aLaterConversationDoesNotHideAnEarlierUnansweredResearchBubble() {
        val earlier = ChatMessage("user", "pending research", 10)
        val next = ChatMessage("user", "unrelated newer question", 11)
        val answered = ChatMessage("assistant", "response for newer question", 12)
        assertEquals(listOf(earlier), pendingResearchCandidates(history + listOf(earlier, next, answered)))
        assertEquals(listOf(next, earlier), pendingResearchCandidates(history + listOf(earlier, next)))
    }

    @Test fun resumingAnOlderResearchBubbleDoesNotMarkTheNewerOneAnswered() {
        val older = ChatMessage("user", "older", 10)
        val later = ChatMessage("user", "newer", 11)
        val reply = ChatMessage("assistant", "older result", 12)
        val written = SendPlan.withReplyAtOrigin(listOf(older, later), older, reply, resumeOlderResearch = true)
        assertEquals(listOf(older, reply, later), written)
        assertEquals(listOf(later), pendingResearchCandidates(written))
    }

}
