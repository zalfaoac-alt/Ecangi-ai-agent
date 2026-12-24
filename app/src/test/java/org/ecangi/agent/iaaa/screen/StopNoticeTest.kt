package org.ecangi.agent.iaaa.screen

import org.ecangi.agent.iaaa.screen.StopNotice.FINISHING
import org.ecangi.agent.iaaa.screen.StopNotice.NOT_SAVED
import org.ecangi.agent.iaaa.screen.StopNotice.STOPPED
import org.junit.Assert.assertEquals
import org.junit.Test

class StopNoticeTest {
    @Test fun everyStateSaysOnlyWhatIsTrue() {
        fun said(saved: Boolean, finishing: Boolean) = StopNotice.of(stopped = true, saved, finishing)
        assertEquals(listOf(STOPPED), said(saved = true, finishing = false))
        assertEquals("not plainly stopped yet", listOf(FINISHING), said(saved = true, finishing = true))
        assertEquals(listOf(NOT_SAVED), said(saved = false, finishing = false))
        assertEquals("neither hides the other", listOf(NOT_SAVED, FINISHING), said(saved = false, finishing = true))
    }

    @Test fun nothingIsSaidAboutStopWhileHeIsNotStopped() {
        for (saved in listOf(true, false)) for (finishing in listOf(true, false))
            assertEquals(emptyList<StopNotice>(), StopNotice.of(stopped = false, saved, finishing))
    }
}
