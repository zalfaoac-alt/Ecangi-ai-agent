package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.actions.ActionEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WaitingActionsDialogTest {
    @Test fun theEndingIsSaidInWords() {
        assertEquals("Done", waitingOutcome(ToolExecutionRecord("1", "dial", true, "{}")))
        assertTrue(waitingOutcome(null).contains("no longer"))
        assertTrue(waitingOutcome(ToolExecutionRecord("1", "", false, "STOPPED_BY_OWNER")).contains("stopped"))
    }

    @Test fun theRecordNamesHisWordsAndWhatTheActCameAfter() {
        val e = ActionEntry(50, "remind_at", "", "", false, ActionEntry.Source.HIS_APPROVAL, ActionEntry.End.DONE, "",
            0, chat = "c", after = listOf("web_search", "read_web_page", "read_document"))
        val chat = ChatSession("c", "t", listOf(ChatMessage("user", "remind me", 40), ChatMessage("user", "later",
            60)), 0)
        assertEquals("It came from your words: “remind me”", ActionLogWords.order(e, listOf(chat)))
        assertNull(ActionLogWords.order(e, emptyList()))
        assertTrue(ActionLogWords.after(e.after)!!.contains("the internet · a file"))
        assertNull(ActionLogWords.after(emptyList()))
    }
}
