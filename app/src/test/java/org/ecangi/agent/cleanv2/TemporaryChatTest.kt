package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class TemporaryChatTest {
    @Test fun onlyPublicResearchClockAndLocalArithmeticAreAvailable() {
        listOf("arithmetic", "get_time", "web_search", "read_web_page").forEach { assertTrue(it, TemporaryChat.permitsTool(it)) }
        listOf("remember", "recall", "forget", "read_saved_file", "read_document", "save_to_file",
            "find_contact", "project_update", "list_schedules", "task_start", "set_alarm", "screen_tap", "unknown")
            .forEach { assertFalse(it, TemporaryChat.permitsTool(it)) }
    }

    @Test fun aTemporaryChatIsNeverSaved() {
        assertFalse(TemporaryChat.saved("t", "t"))
        assertTrue(TemporaryChat.saved("a", "t"))
        assertTrue(TemporaryChat.saved("a", null))
    }
}
