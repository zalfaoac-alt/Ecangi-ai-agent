package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Test

class FloatingMicHoldsTest {
    @Test fun stoppingDictationCannotReleaseTheConversationHold() {
        var clock = 100L
        val events = mutableListOf<Boolean>()
        val holds = FloatingMicHolds({ clock }) { paused -> events += paused; paused }
        val talk = Any()
        val dictation = Any()
        assertEquals(500L, holds.hold(talk))
        clock += 125
        assertEquals(375L, holds.hold(dictation))
        holds.release(dictation)
        assertEquals(listOf(true), events)
        clock += 500
        assertEquals(0L, holds.hold(talk))
        holds.release(talk)
        assertEquals(listOf(true, false), events)
    }

    @Test fun duplicateOrForeignReleasesNeverReleaseAnotherOwnerAndReconnectionReappliesPause() {
        val events = mutableListOf<Boolean>()
        var clock = 0L
        val holds = FloatingMicHolds({ clock }) { paused -> events += paused; events.size > 1 && paused }
        val first = Any()
        val second = Any()
        assertEquals(0L, holds.hold(first)) // No overlay was present yet.
        holds.hold(second)
        holds.release(Any())
        holds.release(first)
        holds.release(first)
        assertEquals(listOf(true), events)
        holds.overlayConnected()
        assertEquals(listOf(true, true), events)
        clock += 25
        assertEquals(475L, holds.hold(second))
        holds.release(second)
        holds.overlayConnected()
        assertEquals(listOf(true, true, false), events)
    }
}
