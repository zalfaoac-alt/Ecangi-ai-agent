package org.ecangi.agent.iaaa.governance

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Corrective register F-S01: one policy decides what a module tool may do. A tool may be labelled READ_ONLY in the
 * module only when the central gate treats it as reading; anything that changes something needs the owner's words.
 */
class SingleAuthorizationTest {
    private fun ask(tool: String, text: String, attended: Boolean = true, stopped: Boolean = false) =
        ActionGate.decide(ActionGate.Request(tool, text, "", attended, stopped))

    @Test fun readingNeedsNothingFromHim() {
        assertTrue(ask("list_schedules", "").allowed)
    }

    @Test fun anUnknownToolIsRefused() {
        assertFalse(ActionGate.decide(ActionGate.Request("not_a_tool", "do it", "", true, false)).allowed)
    }

    @Test fun aChangeWithNoOwnerMessageIsRefused() {
        assertFalse(ask("dial", "").allowed)
    }

    @Test fun aChangeNotAskedInHisOwnWordsIsRefused() {
        assertFalse(ask("dial", "what is the weather").allowed)
    }

    @Test fun nothingChangesWhileHeIsAway() {
        assertFalse(ask("photos_trash", "trash that photo", attended = false).allowed)
    }

    @Test fun stopAlwaysWins() {
        assertFalse(ask("list_schedules", "list", stopped = true).allowed)
    }
}
