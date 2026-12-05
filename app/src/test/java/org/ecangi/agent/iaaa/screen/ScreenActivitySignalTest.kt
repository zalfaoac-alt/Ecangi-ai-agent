package org.ecangi.agent.iaaa.screen

import org.ecangi.agent.iaaa.screen.ScreenActivitySignal.Operation
import org.ecangi.agent.iaaa.screen.ScreenActivitySignal.Phase
import org.junit.Assert.*
import org.junit.Test

class ScreenActivitySignalTest {
    @Test fun activeAndRecentAreDistinctAndExpireWithoutClaimingSuccess() {
        val signal = ScreenActivitySignal()
        assertNull(signal.state(0))
        val lease = signal.begin("fixture.app", Operation.READ, 10)
        assertEquals(Phase.ACTIVE, signal.state(20)?.phase)
        signal.finish(lease, 30)
        assertEquals(Phase.RECENT, signal.state(729)?.phase)
        assertNull(signal.state(730))
    }

    @Test fun switchingAppAndStoppingHideTheMarkerAndIgnoreLateFinish() {
        val signal = ScreenActivitySignal()
        val first = signal.begin("fixture.one", Operation.TAP, 0)
        signal.onWindow("fixture.two")
        signal.finish(first, 10)
        assertNull(signal.state(11))
        val next = signal.begin("fixture.two", Operation.TYPE, 20)
        signal.clear()
        signal.finish(next, 21)
        assertNull(signal.state(21))
    }

    @Test fun lateCompletionCannotEndNewWorkAndLostCallbackCannotKeepTheLightOn() {
        val signal = ScreenActivitySignal()
        val first = signal.begin("fixture.one", Operation.TAP, 0)
        signal.begin("fixture.one", Operation.TYPE, 100)
        signal.finish(first, 200)
        assertEquals(Operation.TYPE, signal.state(201)?.operation)
        assertEquals(Phase.ACTIVE, signal.state(3099)?.phase)
        assertNull(signal.state(3100))
    }
    @Test fun abandonedSwipeCannotLeaveARecentCueOrClearNewerWork() {
        val signal = ScreenActivitySignal()
        val refused = signal.begin("fixture.app", ScreenActivitySignal.Operation.SWIPE, 0)
        signal.abandon(refused)
        assertNull(signal.state(5))
        signal.finish(refused, 6)
        assertNull(signal.state(7))

        val old = signal.begin("fixture.app", ScreenActivitySignal.Operation.SWIPE, 10)
        val latest = signal.begin("fixture.app", ScreenActivitySignal.Operation.READ, 15)
        signal.abandon(old)
        assertEquals(ScreenActivitySignal.Operation.READ, signal.state(20)?.operation)
        signal.finish(latest, 21)
        assertEquals(ScreenActivitySignal.Phase.RECENT, signal.state(22)?.phase)
    }
}
