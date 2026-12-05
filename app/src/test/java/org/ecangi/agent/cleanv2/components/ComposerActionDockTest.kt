package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test

class ComposerActionDockTest {
    @Test fun approvalAllowsEndingVoiceButBlocksNewDockWork() {
        for (busy in listOf(false, true)) {
            assertEquals(ComposerDockAvailability(false, false, false), composerDockAvailability(busy, true, false))
            assertEquals(ComposerDockAvailability(false, true, false), composerDockAvailability(busy, true, true))
        }
    }

    @Test fun busyConversationDoesNotBlockOpeningTasksOrStoppingVoice() {
        assertEquals(ComposerDockAvailability(false, false, true), composerDockAvailability(true, false, false))
        assertEquals(ComposerDockAvailability(false, true, true), composerDockAvailability(true, false, true))
    }

    @Test fun idleDockAllowsEachEntryPoint() {
        for (talking in listOf(false, true)) {
            assertEquals(ComposerDockAvailability(true, true, true), composerDockAvailability(false, false, talking))
        }
    }
}
