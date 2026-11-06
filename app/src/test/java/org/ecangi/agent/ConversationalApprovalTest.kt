package org.ecangi.agent

import org.junit.Assert.*
import org.junit.Test

class ConversationalApprovalTest {
    @Test fun acceptsYesAfterExplicitNoteProposal() {
        val history = listOf(ChatLine("user", "ذكرني أن أشرب الماء"), ChatLine("assistant", "هل تريد حفظ ملاحظة لشرب الماء؟"))
        assertTrue(ConversationalApproval.allowsNoteSave("نعم", history))
    }

    @Test fun rejectsUnrelatedYesForNote() {
        assertFalse(ConversationalApproval.allowsNoteSave("نعم", listOf(ChatLine("assistant", "هل تريد معرفة الوقت؟"))))
    }

    @Test fun acceptsDirectSaveCommand() {
        assertTrue(ConversationalApproval.allowsNoteSave("احفظ ملاحظة لشرب الماء", emptyList()))
    }

    @Test fun acceptsReminderApprovalOnlyWithPriorRequest() {
        val history = listOf(ChatLine("user", "ذكرني بعد 5 دقائق أن أشرب الماء"), ChatLine("assistant", "هل تريد تذكيراً؟"))
        assertTrue(ConversationalApproval.allowsReminder("نعم", history))
        assertFalse(ConversationalApproval.allowsReminder("نعم", listOf(ChatLine("assistant", "هل تريد تذكيراً؟"))))
    }
}
