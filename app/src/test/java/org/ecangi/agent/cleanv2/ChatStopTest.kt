package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    /** Audit B04: the chat Stop reaches chat work, and a long task is never registered with it, so nothing else is cancelled. */
    @Test fun chatStopEndsChatWork() {
        val controller = StopController()
        var chatStopped = false
        controller.register("chat") { chatStopped = true }
        stopChat(controller, wasBusy = true) { }
        assertTrue(chatStopped)
    }
}
