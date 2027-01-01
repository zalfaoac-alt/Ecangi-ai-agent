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

    /** Dot, 63accf68: a picture, a recording or a scanned page is stopped where it would leave, not only by a tool's
     * name. */
    @Test fun nothingHeAttachedLeavesInStrictMode() {
        val gates = mapOf("cleanv2/VisionReading.kt" to "GeminiVisionClient(",
            "cleanv2/AudioTranscriber.kt" to "GeminiVisionClient(")
        gates.forEach { (name, sending) ->
            val text = java.io.File("src/main/java/org/ecangi/agent/$name").readText()
            assertTrue(name, text.indexOf("StrictLocal.requireOutside()") in 0 until text.indexOf(sending))
        }
        assertTrue(StrictLocal.kept("a.jpg").startsWith("a.jpg was not sent"))
    }
}
