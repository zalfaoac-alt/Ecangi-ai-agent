package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.actions.ActionEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionLogViewTest {
    private fun entry(tool: String, target: String = "", reads: Boolean = false) =
        ActionEntry(0, tool, target, "mine", reads,
        ActionEntry.Source.HIS_MESSAGE, ActionEntry.End.UNKNOWN, "", 3_200)

    @Test fun `every ending and every source has its own words`() {
        assertEquals(ActionEntry.End.entries.size, ActionEntry.End.entries.map(ActionLogWords::end).toSet().size)
        assertEquals(ActionEntry.Source.entries.size,
            ActionEntry.Source.entries.map(ActionLogWords::source).toSet().size)
    }

    @Test fun `a tool without a title is described and its technical name is not shown`() {
        val title = ActionLogWords.title(entry("composio_execute", "slack"), "ar")
        assertTrue(title.contains("slack") && title.contains("mine"))
        assertFalse(title.contains("composio_execute"))
        assertTrue(ActionLogWords.title(entry("set_alarm"), "ar").startsWith("ضبط منبه"))
    }

    @Test fun `the time it took is said from one second on`() {
        assertNull(ActionLogWords.took(999))
        assertTrue(ActionLogWords.took(3_200)!!.contains("3"))
        assertTrue(ActionLogWords.details(entry("dial")).contains("1970"))
    }

    @Test fun `every answer to an undo has its own words, and an undone action says so`() {
        val all = org.ecangi.agent.iaaa.actions.ActionUndo.Outcome.entries
        assertEquals(all.size, all.map(ActionLogWords::undo).toSet().size)
        val done = ActionLogWords.undo(org.ecangi.agent.iaaa.actions.ActionUndo.Outcome.UNDONE)
        assertFalse(done in ActionLogWords.details(entry("remind_at")))
        assertTrue(done in ActionLogWords.details(entry("remind_at").copy(undone = 5)))
    }
}
