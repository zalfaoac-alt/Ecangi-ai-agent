package org.ecangi.agent.cleanv2.components

import org.junit.Assert.*
import org.junit.Test

class DialogsTest {
    @Test fun deletionAndFileApprovalHaveDistinctTitles() {
        assertEquals("Approve deleting memory?", approvalTitle("forget"))
        assertEquals("Approve saving a file?", approvalTitle("save_to_file"))
    }
}
