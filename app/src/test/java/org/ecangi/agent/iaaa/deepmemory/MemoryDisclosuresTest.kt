package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.MemoryDisclosures.Operation
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class MemoryDisclosuresTest {
    @Test fun aHistorySaveFailureDoesNotHideASummaryFailureOrReportACompletedTurnAsFailed() {
        val reports = MemoryDisclosures()
        reports.report(Operation.HISTORY, false)
        reports.report(Operation.SUMMARY, false, "chat-a")
        reports.report(Operation.HISTORY, true)
        assertEquals(setOf(Operation.SUMMARY), reports.failures.value.keys)
        assertTrue(MemoryDisclosures.notice(reports.failures.value.keys).contains("تعذّر تحديث ملخص"))
        assertFalse(MemoryDisclosures.notice(reports.failures.value.keys).contains("chat-a"))
    }

    @Test fun aSummarySkippedOrSavedForAnotherChatDoesNotClearAnUnresolvedFailure() {
        val reports = MemoryDisclosures()
        reports.report(Operation.SUMMARY, false, "chat-a")
        reports.report(Operation.SUMMARY, null, "chat-a")
        reports.report(Operation.SUMMARY, true, "chat-b")
        assertEquals(setOf("chat-a"), reports.failures.value[Operation.SUMMARY])
        reports.report(Operation.SUMMARY, true, "chat-a")
        assertTrue(reports.failures.value.isEmpty())
    }

    @Test fun blankOrUnpersistedSummaryIsFailureNotSuccess() {
        val old = SessionSummaries.Summary(4, "old text")
        assertFalse(MemoryDisclosures.savedSummary(8, " ", old))
        assertFalse(MemoryDisclosures.savedSummary(8, "updated text", old))
        assertFalse(MemoryDisclosures.savedSummary(8, "updated text", SessionSummaries.Summary(8, "different text")))
        assertTrue(MemoryDisclosures.savedSummary(8, " updated text ", SessionSummaries.Summary(8, "updated text")))
    }

    @Test fun failureAndCancellationAreNotConflated() = runBlocking {
        assertEquals(false, MemoryDisclosures.outcome { throw IOException("fixture") })
        assertNull(MemoryDisclosures.outcome { null })
        val stop = CancellationException("fixture stop")
        assertSame(stop, runCatching { MemoryDisclosures.outcome { throw stop } }.exceptionOrNull())
    }
    @Test fun successfulEditDoesNotClearASeparateFailedChatSave() {
        val reports = MemoryDisclosures()
        val history = org.ecangi.agent.cleanv2.ChatHistoryManager
        reports.report(Operation.HISTORY, false, history.TURN_SAVE)
        reports.report(Operation.HISTORY, false, history.USER_EDIT)
        reports.report(Operation.HISTORY, true, history.USER_EDIT)
        assertEquals(setOf(history.TURN_SAVE), reports.failures.value[Operation.HISTORY])
    }

}
