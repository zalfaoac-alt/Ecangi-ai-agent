package org.ecangi.agent.cleanv2.components

import org.junit.Assert.*
import org.junit.Test

class ChatInputBarTest {
    @Test fun backgroundButtonIsOnlyForNonEmptyInputAndNotBusy() {
        assertFalse(showBackgroundTaskButton("", false))
        assertFalse(showBackgroundTaskButton("hello", true))
        assertTrue(showBackgroundTaskButton("a task", false))
    }
}
