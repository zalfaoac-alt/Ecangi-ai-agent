package org.ecangi.agent.iaaa.execution

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Corrective R02: he is here when Eagle is on screen or his voice session is on, and not otherwise. */
class AppPresenceTest {
    @Test fun offScreenWithoutVoiceHeIsNotHere() {
        AppPresence.onScreen.set(false)
        assertFalse(AppPresence.here(voiceOn = false))
    }

    @Test fun onScreenHeIsHere() {
        AppPresence.onScreen.set(true)
        try { assertTrue(AppPresence.here()) } finally { AppPresence.onScreen.set(false) }
    }

    @Test fun aVoiceSessionCountsAsHereEvenOffScreen() {
        AppPresence.onScreen.set(false)
        assertTrue(AppPresence.here(voiceOn = true))
    }
}
