package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class VoiceOutputMuteTest {
    private class Pref(var saved: Boolean = false) : VoiceOutputMute.Preference {
        val writes = mutableListOf<Boolean>()
        override fun readMuted() = saved
        override fun writeMuted(muted: Boolean) { writes += muted; saved = muted }
    }

    @Test fun muteStopsEveryOwnerBeforePersistenceAndUnmuteNeverReplays() {
        val pref = Pref()
        val state = VoiceOutputMute(pref)
        val stopped = mutableListOf<String>()
        state.registerStop {
            assertTrue(state.muted.value)
            assertTrue(pref.writes.isEmpty())
            stopped += "chat"
        }
        state.registerStop {
            assertTrue(state.muted.value)
            assertTrue(pref.writes.isEmpty())
            stopped += "floating"
        }
        state.setMuted(true)
        state.setMuted(true)
        assertEquals(listOf("chat", "floating"), stopped)
        assertEquals(listOf(true), pref.writes)
        assertTrue(VoiceOutputMute(pref).muted.value)
        state.setMuted(false)
        assertEquals(listOf("chat", "floating"), stopped)
        assertEquals(listOf(true, false), pref.writes)
        assertFalse(VoiceOutputMute(pref).muted.value)
    }

    @Test fun closedOrBrokenPlaybackOwnerCannotPreventSilencingOthers() {
        val state = VoiceOutputMute(Pref())
        var closedInvoked = false
        val unregister = state.registerStop { closedInvoked = true }
        unregister()
        state.registerStop { error("engine unavailable") }
        var liveStopped = false
        state.registerStop { liveStopped = true }
        state.setMuted(true)
        assertTrue(liveStopped)
        assertFalse(closedInvoked)
    }

    @Test fun preferenceReadFailureStartsMutedRatherThanSpeaking() {
        val state = VoiceOutputMute(object : VoiceOutputMute.Preference {
            override fun readMuted(): Boolean = error("unreadable settings")
            override fun writeMuted(muted: Boolean) = Unit
        })
        assertTrue(state.muted.value)
    }

    @Test fun oldSpeechEchoCallbackCannotRunAfterMuteOrSupersession() {
        val callbacks = mutableListOf<Runnable>()
        var starts = 0
        val echo = SpeechEchoDelay({ item, delay ->
            assertEquals(200L, delay)
            callbacks += item
        }, { /* Model an already-dequeued Android callback: cancellation still invalidates it. */ })
        echo.afterStart { starts++ }
        val muted = VoiceOutputMute(Pref())
        muted.registerStop(echo::cancel)
        muted.setMuted(true)
        callbacks[0].run()
        muted.setMuted(false)
        callbacks[0].run()
        echo.afterStart { starts++ }
        echo.afterStart { starts += 10 }
        callbacks[1].run()
        assertEquals(0, starts)
        callbacks[2].run()
        callbacks[2].run()
        assertEquals(10, starts)
    }
}
