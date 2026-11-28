package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.junit.Assert.*
import org.junit.Test

class AttachmentEchoGuardTest {
    private val attachment = (1..100).joinToString(" ") { "source$it" }
    private fun reply(copied: Int) = (1..100).joinToString(" ") {
        if (it <= copied) "source$it" else "analysis$it"
    }
    private fun display(text: String, attached: String) =
        ChatTurn.reply(AgentAnswer(text, emptyList(), 1), AnswerSourceFlow(),
            { "FAILED:$it" }, attachmentText = attached)

    @Test fun T2a_aboveThresholdRejectedWithReason() {
        val text = reply(AttachmentEchoGuard.MAX_OVERLAP_PERCENT + 1)
        val decision = AttachmentEchoGuard.check(attachment, text)
        assertEquals(AttachmentEchoGuard.REJECTION_REASON, decision.reason)
        assertEquals(AttachmentEchoGuard.REJECTION_TEXT, display(text, attachment).message.content)
    }

    @Test fun T2b_belowThresholdAccepted() {
        val text = reply(AttachmentEchoGuard.MAX_OVERLAP_PERCENT - 1)
        assertNull(AttachmentEchoGuard.check(attachment, text).reason)
        assertEquals(text, display(text, attachment).message.content)
        assertNull(AttachmentEchoGuard.check(attachment, reply(AttachmentEchoGuard.MAX_OVERLAP_PERCENT)).reason)
    }

    @Test fun T2c_emptyAttachmentAccepted() {
        val text = reply(100)
        assertNull(AttachmentEchoGuard.check("", text).reason)
        assertEquals(text, display(text, "").message.content)
    }

    @Test fun T2d_rejectionDoesNotExposeRejectedReply() {
        val text = reply(AttachmentEchoGuard.MAX_OVERLAP_PERCENT + 1)
        val result = display(text, attachment)
        assertEquals(AttachmentEchoGuard.REJECTION_TEXT, result.message.content)
        assertFalse(result.message.content.contains(text))
        assertNull(result.message.rawReply)
        assertNull(result.message.verification)
        assertNull(result.lines)
        assertNull(result.cited)
    }
}
