package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalTextsTest {
    private val fileTitle = approvalTitle("save_to_file")
    private val fileBody = approvalExplanation("save_to_file")

    @Test fun mcpReadAndDiscoverNeverBorrowTheSaveFileWording() {
        listOf("mcp_read", "mcp_discover").forEach {
            assertTrue(it, approvalTitle(it) != fileTitle)
            assertTrue(it, approvalExplanation(it) != fileBody)
            listOf(true, false).forEach { arabic ->
                assertFalse(it, oneLanguage(approvalTitle(it), arabic).contains("file", ignoreCase = true))
                assertFalse(it, oneLanguage(approvalTitle(it), arabic).contains("ملف"))
            }
        }
    }

    @Test fun mcpReadSaysItReadsFromAnOutsideServerAndShowsTheInput() {
        assertTrue(oneLanguage(approvalTitle("mcp_read"), false).contains("external server"))
        assertTrue(oneLanguage(approvalExplanation("mcp_read"), false).contains("see the input"))
        assertTrue(oneLanguage(approvalTitle("mcp_read"), true).contains("خادم خارجي"))
        assertTrue(oneLanguage(approvalExplanation("mcp_read"), true).contains("المدخلات"))
    }

    @Test fun mcpDiscoverSaysItSearchesTheRegistryAndAddsNothing() {
        assertTrue(oneLanguage(approvalTitle("mcp_discover"), false).contains("registry"))
        assertTrue(oneLanguage(approvalExplanation("mcp_discover"), false).contains("nothing is added"))
        assertTrue(oneLanguage(approvalTitle("mcp_discover"), true).contains("سجل"))
        assertTrue(oneLanguage(approvalExplanation("mcp_discover"), true).contains("لن يُضاف شيء"))
    }

    @Test fun aToolSearchSaysWhereItsTextGoesAndThatNothingRuns() {
        assertTrue(oneLanguage(approvalTitle("tool_find"), false).contains("tools"))
        assertTrue(oneLanguage(approvalExplanation("tool_find"), false).contains("nothing is run"))
        assertTrue(oneLanguage(approvalTitle("tool_find"), true).contains("أدوات"))
        assertTrue(oneLanguage(approvalExplanation("tool_find"), true).contains("لن يُشغَّل شيء"))
    }

    @Test fun everyApprovableToolExceptSaveToFileHasItsOwnTitle() {
        val generic = org.ecangi.agent.cleanv2.SessionToolApproval.APPROVABLE
            .filter { it != "save_to_file" && approvalTitle(it) == fileTitle }
        assertTrue("these approvable tools fall back to the save-file title: $generic", generic.isEmpty())
    }
}
