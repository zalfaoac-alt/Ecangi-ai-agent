package org.ecangi.agent.iaaa.progress

import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.progress.WorkLog.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkReporterTest {
    private fun events(vararg kinds: Kind) = kinds.mapIndexed { n, kind -> WorkLog.Event(n.toLong(), kind, "k$n", "") }

    @Test fun workThatEndedInTheMiddleOfAStepWasCut() {
        assertTrue(WorkReporter.cutOff(events(Kind.STARTED, Kind.READING)))
        assertFalse(WorkReporter.cutOff(events(Kind.READING, Kind.CLOSED)))
        assertFalse(WorkReporter.cutOff(emptyList()))
    }

    @Test fun eachWorkHasItsOwnNoticeAndItsNewsNeverReplacesTheLastingOne() {
        assertNotEquals(WorkReporter.frontId("a"), WorkReporter.frontId("b"))
        assertTrue(WorkReporter.frontId("a") > 0)
        val said = WorkReporter.answer("a", "half way")
        assertEquals(listOf(NoticeKind.WORK_NEWS, WorkReporter.newsKey("a"), "half way", "a"),
            listOf(said.kind, said.key, said.body, said.about))
        assertNotEquals(WorkReporter.frontId("a"), said.id)
    }
}
