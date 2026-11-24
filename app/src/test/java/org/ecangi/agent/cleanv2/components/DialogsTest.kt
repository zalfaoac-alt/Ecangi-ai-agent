package org.ecangi.agent.cleanv2.components

import org.junit.Assert.*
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
}
