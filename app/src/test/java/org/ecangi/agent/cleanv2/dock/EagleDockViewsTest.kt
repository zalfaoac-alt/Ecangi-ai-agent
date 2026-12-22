package org.ecangi.agent.cleanv2.dock

import org.junit.Assert.assertEquals
import org.junit.Test

class EagleDockViewsTest {
    @Test fun actionsCallTheMatchingHandlers() {
        val calls = mutableListOf<String>()
        val actions = DockActions(
            { calls += "send" }, { calls += "stop" }, { calls += "close" }, { calls += "decide$it" }
        ) { calls += "typing" }
        actions.send(); actions.stop(); actions.close(); actions.decide(true); actions.typing()
        assertEquals(listOf("send", "stop", "close", "decidetrue", "typing"), calls)
    }
}
