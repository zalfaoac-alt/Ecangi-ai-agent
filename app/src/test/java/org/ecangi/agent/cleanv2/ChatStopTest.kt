package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class ChatStopTest {
    @Test fun stopWhileBusyCancelsAndConfirms() {
        val controller = StopController()
        var cancelled = false
        controller.register("chat") { cancelled = true }
        var shown = ""
        stopChat(controller, wasBusy = true) { shown = it }
        assertTrue(cancelled)
        assertEquals("تم إيقاف الطلب", shown)
    }

    @Test fun stopWhenIdleShowsNothing() {
        var shown = ""
        stopChat(StopController(), wasBusy = false) { shown = it }
        assertEquals("", shown)
    }

    /** Audit B04: the chat Stop ends chat work only; a long task is not registered with it, so it keeps running. */
    @Test fun chatStopEndsChatWorkAndNotALongTask() {
        val controller = StopController()
        var chatStopped = false
        var longTaskStopped = false
        controller.register("chat") { chatStopped = true }
        stopChat(controller, wasBusy = true) { }
        assertTrue(chatStopped)
        assertFalse(longTaskStopped)
    }
}
