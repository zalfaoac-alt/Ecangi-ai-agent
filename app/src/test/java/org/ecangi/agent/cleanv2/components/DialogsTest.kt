package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogsTest {
    @Test fun deletionAndFileApprovalHaveDistinctTitles() {
        assertEquals("Approve deleting memory?", approvalTitle("forget"))
        assertEquals("Approve saving a file?", approvalTitle("save_to_file"))
        assertEquals("Approve saving to memory?", approvalTitle("remember"))
        assertEquals("Approve opening this page?", approvalTitle("read_web_page"))
    }

    @Test fun everyApprovableToolExplainsWhatWillHappen() {
        listOf("forget", "remember", "read_web_page", "save_to_file").forEach {
            assertTrue(approvalExplanation(it).isNotBlank())
        }
        assertTrue(approvalExplanation("read_web_page").contains("send information"))
    }

    @Test fun whatsAppExternalSendAndLocalSaveNeverShareAnApprovalLabel() {
        val send = whatsAppApprovalResources("whatsapp_business_send", true)
        val analyze = whatsAppApprovalResources("whatsapp_business_analyze", true)
        val save = whatsAppApprovalResources("remember", true)
        val project = whatsAppApprovalResources("whatsapp_business_commitment", true)
        assertEquals(org.ecangi.agent.R.string.wa_approve_send_title to org.ecangi.agent.R.string.wa_approve_send_body,
            send)
        assertEquals(4, listOf(send, analyze, save, project).distinct().size)
        assertNull(whatsAppApprovalResources("remember", false))
        assertNull(whatsAppApprovalResources("save_to_file", false))
    }
}
