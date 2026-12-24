package org.ecangi.agent.iaaa.governance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrictLocalTest {
    @Test fun outsideToolsAreRefusedOnlyWhileTheModeIsOn() {
        listOf("web_search", "read_web_page", "composio_execute", "mcp_act", "council_ask", "gmail_list",
            "photos_describe").forEach {
            assertTrue(it, StrictLocal.refuses(it, true))
            assertFalse(it, StrictLocal.refuses(it, false))
        }
    }

    @Test fun phoneOnlyToolsAlwaysRun() {
        listOf("read_calendar", "set_alarm", "photos_find", "screen_read", "open_app", "create_document")
            .forEach { assertFalse(it, StrictLocal.refuses(it, true)) }
    }

    @Test fun everyOutsideToolIsClassifiedByTheGateOrIsACoreWebTool() {
        val core = setOf("web_search", "read_web_page")
        listOf("composio_search", "mcp_read", "tool_find", "youtube_video", "creative_insight", "gmail_thread")
            .forEach { assertTrue(it, ActionGate.categoryOf(it) != null || it in core) }
    }

    @Test fun titlesAndNoteExistInThreeLanguages() {
        listOf("ar", "en", "fr").forEach { l ->
            assertTrue(StrictLocal.title(l, true) != StrictLocal.title(l, false))
            assertTrue(StrictLocal.note(l).isNotBlank())
        }
        assertEquals("Strict local mode: off", StrictLocal.title("en", false))
    }
}
