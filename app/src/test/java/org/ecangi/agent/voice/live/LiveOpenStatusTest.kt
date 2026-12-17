package org.ecangi.agent.voice.live

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.junit.Assert.*
import org.junit.Test

class LiveOpenStatusTest {
    private fun record(name: String = "open_app", ok: Boolean = true, success: Boolean = true) =
        ToolExecutionRecord("1", name, success, """{"ok":$ok,"elements":[{"text":"PRIVATE"}]}""")
    @Test fun openStatusDoesNotDiscloseScreen() {
        val text = LiveOpenStatus.from(listOf(record()))!!
        assertFalse(text.contains("PRIVATE"))
        assertTrue(text.contains("متابعة المحادثة"))
    }
    @Test fun refusesFailuresAndOtherTools() {
        assertNull(LiveOpenStatus.from(listOf(record(ok = false))))
        assertNull(LiveOpenStatus.from(listOf(record(success = false))))
        assertNull(LiveOpenStatus.from(listOf(record(), record("read_calendar"))))
        assertNull(LiveOpenStatus.from(emptyList()))
    }
    @Test fun screenReadsBeforeAndAfterOpenNeverRequireSharingScreenData() {
        val response = LiveOpenStatus.from(listOf(record("screen_read"), record(), record("screen_read")))!!
        assertFalse(response.contains("PRIVATE"))
        assertEquals(LiveOpenStatus.from(listOf(record())), response)
    }
    @Test fun screenReadAloneAndMixedActionsAreNotAnOpenResult() {
        assertNull(LiveOpenStatus.from(listOf(record("screen_read"))))
        assertNull(LiveOpenStatus.from(listOf(record(), record("screen_tap"))))
        assertNull(LiveOpenStatus.from(listOf(record(ok = false), record("screen_read"))))
        assertNull(LiveOpenStatus.from(listOf(record(), record(ok = false))))
    }
}
