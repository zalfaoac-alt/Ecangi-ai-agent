package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertTrue
import org.junit.Test

class McpToolsScreenTest {
    @Test fun anOutsideToolCallAsksInPlainWordsInBothLanguages() {
        assertTrue(oneLanguage(approvalTitle("mcp_act"), false).contains("external tool"))
        assertTrue(oneLanguage(approvalTitle("mcp_act"), true).contains("أداة خارجية"))
        assertTrue(oneLanguage(approvalExplanation("mcp_act"), false).contains("may change something"))
    }

    @Test fun addingAServerAsksAndPromisesNothingRunsUnapproved() {
        assertTrue(oneLanguage(approvalTitle("mcp_add_server"), false).contains("tool server"))
        assertTrue(oneLanguage(approvalExplanation("mcp_add_server"),
            false).contains("nothing from it runs without your approval"))
    }
}
