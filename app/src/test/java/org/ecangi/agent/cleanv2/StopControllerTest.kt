package org.ecangi.agent.cleanv2

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class StopControllerTest {
    @Test fun stopsAllThreeJobsExactlyOnce() {
        val controller = StopController()
        val stopped = mutableListOf<String>()
        listOf("chat", "image", "voice").forEach { name ->
            controller.register(name) { stopped.add(name) }
        }
        controller.stop()
        controller.stop()
        assertEquals(listOf("chat", "image", "voice"), stopped)
    }
    @Test fun conversationStopDoesNotCancelIndependentBackgroundWork() {
        val controller = StopController()
        val stopped = mutableListOf<String>()
        listOf("chat", "image", "tts", "voice").forEach { name ->
            controller.register(name) { stopped.add(name) }
        }
        controller.stopAll()
        assertEquals(listOf("chat", "image", "tts", "voice"), stopped)
        controller.register("next") { stopped.add("next") }
        controller.stopAll()
        assertEquals("next", stopped.last())
        assertFalse(stopped.contains("background"))
    }
    @Test fun failureDoesNotPreventOtherCancellation() {
        val controller = StopController()
        var stopped = false
        controller.register("first") { error("failure") }
        controller.register("second") { stopped = true }
        controller.stop()
        assertTrue(stopped)
    }
}
