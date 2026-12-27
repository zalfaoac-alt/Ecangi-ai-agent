package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TurnActivityTest {
    private val tools = listOf("web_search", "read_web_page", "creative_insight", "youtube_video", "read_document",
        "create_document", "edit_document", "arithmetic", "get_time", "think_deeply", "council_ask", "remember",
        "recall",
        "forget", "gmail_list", "gmail_send", "composio_execute", "mcp_act", "photos_move", "screen_read", "open_app",
        "read_calendar", "add_calendar_event", "find_contact", "read_notifications", "remind_at", "set_alarm")

    @Test fun eachKindOfToolSaysWhatItDoes() = tools.forEach {
        assertNotEquals(it, TurnActivity.GENERAL, TurnActivity.arabic(it))
    }

    @Test fun aToolWithoutItsOwnLineClaimsNothingSpecial() =
        assertEquals(TurnActivity.GENERAL, TurnActivity.arabic("tool_find"))

    @Test fun sendingMailIsNeverCalledReadingIt() {
        assertNotEquals(TurnActivity.arabic("gmail_list"), TurnActivity.arabic("gmail_send"))
        assertEquals(TurnActivity.arabic("gmail_send"), TurnActivity.arabic("gmail_reply"))
    }

    @Test fun theLineIsInTheLanguageOfTheAppAndNeverShowsAToolName() {
        speaking("en") { assertEquals("Searching the web…", TurnActivity.text("web_search")) }
        speaking("fr") { assertEquals("Recherche sur Internet…", TurnActivity.text("web_search")) }
        for (language in listOf("ar", "en", "fr")) speaking(language) {
            (tools + "tool_find").forEach { assertFalse(it, TurnActivity.text(it).contains('_')) }
        }
    }
}
