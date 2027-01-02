package org.ecangi.agent.iaaa.notice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeRulesTest {
    private val hour = 3_600_000L
    private fun row(kind: NoticeKind, state: NoticeState, at: Long = 0, mark: String = "m") =
        NoticeLedger.Row("k", kind, 1, mark, state, at, title = "t", body = "b")

    @Test fun quietHoursSilenceWhatHeDidNotAskForAndNeverHisReminder() {
        assertEquals(NoticeSound.SILENT, NoticeRules.sound(NoticeSound.SOUND, NoticeKind.PROMISES, quietNow = true))
        assertEquals(NoticeSound.SOUND, NoticeRules.sound(NoticeSound.SOUND, NoticeKind.PROMISES, quietNow = false))
        assertEquals(NoticeSound.SOUND, NoticeRules.sound(NoticeSound.SOUND, NoticeKind.REMINDER, quietNow = true))
        assertEquals(NoticeSound.SOUND, NoticeRules.sound(NoticeSound.SOUND, NoticeKind.DAILY, quietNow = true))
    }

    @Test fun hisChoiceHoldsAndAReminderIsAtMostSilent() {
        assertEquals(NoticeSound.OFF, NoticeRules.sound(NoticeSound.OFF, NoticeKind.MORNING, quietNow = false))
        assertEquals(NoticeSound.SILENT, NoticeRules.sound(NoticeSound.SILENT, NoticeKind.REMINDER, quietNow = false))
        assertEquals(NoticeSound.SILENT, NoticeRules.sound(NoticeSound.OFF, NoticeKind.REMINDER, quietNow = false))
    }

    @Test fun theMarkKnowsTheSameWordsAndTheSameOccasionOnly() {
        assertEquals(NoticeRules.mark("a", "b", "1"), NoticeRules.mark("a", "b", "1"))
        assertNotEquals(NoticeRules.mark("a", "b", "1"), NoticeRules.mark("a", "b", "2"))
        assertNotEquals(NoticeRules.mark("ab", ""), NoticeRules.mark("a", "b"))
        assertFalse(NoticeRules.mark("secret", "words").contains("secret"))
    }

    @Test fun theSameNoticeIsSaidOnceWhileItShowsOrOnceHeDealtWithIt() {
        val kind = NoticeKind.TASKS
        assertFalse(NoticeRules.repeated(kind, "m", null, showing = false, now = 1))
        assertTrue(NoticeRules.repeated(kind, "m", row(kind, NoticeState.POSTED), showing = true, now = 1))
        assertTrue(NoticeRules.repeated(kind, "m", row(kind, NoticeState.OPENED), showing = false, now = 1))
        assertTrue(NoticeRules.repeated(kind, "m", row(kind, NoticeState.DISMISSED), showing = false, now = 1))
        assertFalse("other words",
            NoticeRules.repeated(kind, "n", row(kind, NoticeState.OPENED), showing = true, now = 1))
        assertFalse("Android lost it",
            NoticeRules.repeated(kind, "m", row(kind, NoticeState.POSTED), showing = false, now = 1))
    }

    @Test fun aRefusedOrWithdrawnNoticeWasNeverSaid() {
        listOf(NoticeState.BLOCKED, NoticeState.OFF, NoticeState.WITHDRAWN).forEach {
            assertFalse(it.name,
                NoticeRules.repeated(NoticeKind.TASKS, "m", row(NoticeKind.TASKS, it), showing = false, now = 1))
        }
    }

    @Test fun aKindMaySayItAgainAfterItsTime() {
        val seen = row(NoticeKind.PROMISES, NoticeState.DISMISSED)
        assertTrue(NoticeRules.repeated(NoticeKind.PROMISES, "m", seen, showing = false, now = hour - 1))
        assertFalse(NoticeRules.repeated(NoticeKind.PROMISES, "m", seen, showing = false, now = hour))
        assertFalse(NoticeRules.repeated(NoticeKind.PROGRESS, "m",
            row(NoticeKind.PROGRESS, NoticeState.POSTED), true, 1))
    }

    @Test fun movingTheClockBackCannotResendAnAlreadyOpenedIdenticalNotice() {
        val seen = row(NoticeKind.PROMISES, NoticeState.OPENED, at = 100 * hour)
        assertTrue(NoticeRules.repeated(NoticeKind.PROMISES, "m", seen, showing = false, now = 99 * hour))
        assertFalse(NoticeRules.repeated(NoticeKind.PROMISES, "new", seen, showing = false, now = 99 * hour))
    }

    @Test fun oldNewsExpiresAndAReminderDoesNot() {
        assertTrue(NoticeRules.expired(NoticeKind.MORNING, 0, 16 * hour))
        assertFalse(NoticeRules.expired(NoticeKind.MORNING, 0, 16 * hour - 1))
        assertFalse(NoticeRules.expired(NoticeKind.REMINDER, 0, Long.MAX_VALUE))
    }

    @Test fun aRestartBringsBackOnlyWhatStillWaitsForHim() {
        val waiting = row(NoticeKind.REMINDER, NoticeState.POSTED)
        val rows = listOf(waiting, row(NoticeKind.TASKS, NoticeState.OPENED),
            row(NoticeKind.TASKS, NoticeState.WITHDRAWN),
            row(NoticeKind.PROGRESS, NoticeState.POSTED), row(NoticeKind.MORNING, NoticeState.POSTED),
            waiting.copy(body = ""))
        assertEquals(listOf(waiting), NoticeRules.lost(rows, emptySet(), 20 * hour))
        assertEquals(emptyList<NoticeLedger.Row>(), NoticeRules.lost(rows, setOf(NoticeIdentity.of(waiting.key, 1)),
            20 * hour))
    }

    /** Dot, NTF-R3: a notice shown again just before its end does not get a second life. */
    @Test fun shownAgainItLivesOnlyWhatWasLeft() {
        val day = 24 * hour
        assertEquals(60_000L, NoticeRules.left(NoticeKind.DAILY, 0, day - 60_000))
        assertEquals("a clock set back gives no longer life", day, NoticeRules.left(NoticeKind.DAILY, hour, 0))
        assertEquals(0L, NoticeRules.left(NoticeKind.REMINDER, 0, day))
    }
}
