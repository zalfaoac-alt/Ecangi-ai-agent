package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class ChatPresentationTest {
    @Test fun removesRuntimeReceiptsFromChatWithoutLosingPrimaryAnswer() {
        val original = "Answer to the question.\n\nExecution evidence: REPORTED\nTool receipts: 0 successful, 0 unsuccessful."
        assertEquals("Answer to the question.", ChatPresentation.visible(original))
    }

    @Test fun removesOldToolLogButKeepsUserMeaning() {
        val original = "The source is not independently verified.\nTool Execution Log: No tools invoked."
        assertEquals("The source is not independently verified.", ChatPresentation.visible(original))
    }

    @Test fun regularDiscussionOfToolNamesIsNotStripped() {
        val original = "A task may have status REPORTED in the database; this is an explanation."
        assertEquals(original, ChatPresentation.visible(original))
    }
}
