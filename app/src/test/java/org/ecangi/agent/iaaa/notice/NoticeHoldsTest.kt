package org.ecangi.agent.iaaa.notice

import org.ecangi.agent.iaaa.promises.CommitmentActor
import org.ecangi.agent.iaaa.promises.CommitmentChange
import org.ecangi.agent.iaaa.promises.CommitmentStage
import org.ecangi.agent.iaaa.promises.CommitmentTrack
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dot, NTF-R3: a restart brings back only what still holds. */
class NoticeHoldsTest {
    private val hour = "2027-01-04T09:00"
    private val row = NoticeLedger.Row("reminder:r1", NoticeKind.REMINDER, 1, "m", NoticeState.POSTED, 100,
        title = "t", body = "words", place = NoticePlace.REMINDER, about = "r1", occasion = hour)
    private val rung = ScheduleStore.Entry("r1", false, hour, "x", enabled = false, offer = hour)
    private val promise = PromiseRecord("p1", PromiseKind.OWED_BY_OWNER, "n", "a@example.com", "send", null,
        "t", "m", "q", 1)

    @Test fun aReminderComesBackOnlyForTheOccasionThatRangAndWasNotDealtWith() {
        assertTrue(NoticeHolds.holds(row, rung))
        assertFalse("postponed, cancelled or its subject done", NoticeHolds.holds(row, rung.copy(offer = "")))
        assertFalse("a later one rang since", NoticeHolds.holds(row, rung.copy(offer = "2027-01-05T09:00")))
        assertFalse(NoticeHolds.holds(row, null))
        val daily = ScheduleStore.Entry("r1", true, "09:00", "x", lastRun = hour)
        val dailyRow = row.copy(kind = NoticeKind.DAILY)
        assertFalse(NoticeHolds.holds(row, daily))
        assertTrue(NoticeHolds.holds(dailyRow, daily))
        assertFalse(NoticeHolds.holds(dailyRow, daily.copy(enabled = false)))
    }

    @Test fun anAlertOfPromisesNeverRepeatsWordsThatAreNoLongerTrue() {
        assertEquals(row, NoticeHolds.promises(row, listOf(promise)))
        assertNull(NoticeHolds.promises(row, listOf(promise.copy(status = PromiseStatus.DONE))))
        val kept = promise.copy(id = "p2", status = PromiseStatus.DONE, track = CommitmentTrack(history = listOf(
            CommitmentChange(2, 200, CommitmentStage.FULFILLED, CommitmentActor.OWNER))))
        val back = NoticeHolds.promises(row, listOf(promise, kept))
        assertNotEquals("words", back?.body)
        assertEquals(row.key to row.token, back?.key to back?.token)
    }

    @Test fun anOldDailyResultDoesNotReturnAfterAnotherOccurrenceHasAlreadyRun() {
        val result = row.copy(kind = NoticeKind.DAILY)
        val daily = ScheduleStore.Entry("r1", true, "09:00", "x", lastRun = hour)
        assertTrue(NoticeHolds.holds(result, daily))
        assertFalse(NoticeHolds.holds(result, daily.copy(lastRun = "2027-01-05T09:00")))
    }
}
