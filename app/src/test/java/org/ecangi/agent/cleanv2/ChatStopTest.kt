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
    @Test fun stopResponseDoesNotStopAudioOrSetGlobalStop() {
        val controller = StopController()
        val stopped = mutableListOf<String>()
        listOf("chat", "suggest", "voice", "tts").forEach { name ->
            controller.register(name) { stopped.add(name) }
        }
        stopChat(controller, wasBusy = true) {}
        assertEquals(listOf("chat", "suggest"), stopped)
        controller.stopAudio()
        assertEquals(listOf("chat", "suggest", "tts", "voice"), stopped)
    }
}
