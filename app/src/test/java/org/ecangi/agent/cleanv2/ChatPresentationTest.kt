package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class ChatPresentationTest {
    @Test fun removesReceiptsAndIds() {
        val input = listOf(
            "Answer to the question.",
            "Execution evidence: REPORTED",
            "Tool receipts: 2 successful, 0 unsuccessful.",
            "Task ID: 6ed14933-0fbf-4a15-a149-abceeddd12c2",
            "Task 2fe429a019fb • RUNNING",
            "status: EXECUTED_UNVERIFIED",
            "REPORTED",
            "Tool Execution Log: web_search: completed",
            "User-facing conclusion."
        ).joinToString("\n")
        assertEquals("Answer to the question.\nUser-facing conclusion.",
            ChatPresentation.visible(input))
    }

    @Test fun preservesNormalDiscussionAndEvidence() {
        val natural = "The word REPORTED is a database enum. A task ID is an identifier, not proof."
        assertEquals(natural, ChatPresentation.visible(natural))
    }

    @Test fun removesMachineJsonAndPreservesExplanation() {
        assertEquals("Done.",
            ChatPresentation.visible(
                "Done.\n{\"task_id\":\"123\",\"status\":\"REPORTED\"}"))
    }

    @Test fun inlineMachineReceiptsNeverReachAssistantBubble() {
        val raw = "Completed. Task ID: 6ed14933-0fbf-4a15-a149-abceeddd12c2 " +
            "Execution evidence: REPORTED Tool receipts: 2 successful."
        assertEquals("Completed.", ChatPresentation.visible(raw))
    }

    @Test fun doesNotStripUserFacingResearchStatusInNormalProse() {
        val source = "The article reported two results; their verification remains pending."
        assertEquals(source, ChatPresentation.visible(source))
    }

    @Test fun leavesUserTextAloneWhenCallerDoesNotFilterIt() {
        assertFalse(ChatPresentation.isTechnicalLine(
            "I want to understand why status REPORTED appeared yesterday."))
    }
}
