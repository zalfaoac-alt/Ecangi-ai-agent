package org.ecangi.agent.iaaa.notice

import android.app.Notification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticesTest {
    private val notice = Notice(NoticeKind.REMINDER, "reminder:1", "title", "words", NoticePlace.REMINDER, "1")

    @Test fun onlyAWaitingNoticeKeepsItsWordsAndARefusalKeepsItsReason() {
        val posted = Notices.record(notice, "m", NoticeResult(NoticeOutcome.POSTED), 5)
        assertEquals(NoticeState.POSTED, posted.state)
        assertEquals("words", posted.body)
        val blocked = Notices.record(notice, "m", NoticeResult(NoticeOutcome.BLOCKED, "NOTIFICATIONS_DISABLED"), 5)
        assertEquals(NoticeState.BLOCKED, blocked.state)
        assertEquals("NOTIFICATIONS_DISABLED", blocked.reason)
        assertEquals("", blocked.title + blocked.body)
        assertEquals(NoticeState.OFF, Notices.record(notice, "m", NoticeResult(NoticeOutcome.OFF), 5).state)
    }

    @Test fun repeatedCountsAsDeliveredAndOffOrBlockedDoesNot() {
        assertTrue(NoticeResult(NoticeOutcome.POSTED).delivered)
        assertTrue(NoticeResult(NoticeOutcome.REPEATED).delivered)
        assertFalse(NoticeResult(NoticeOutcome.OFF).delivered)
        assertFalse(NoticeResult(NoticeOutcome.BLOCKED).delivered)
    }

    @Test fun theLockScreenNeverShowsMoreThanHeChose() {
        assertEquals(Notification.VISIBILITY_PRIVATE, Notices.visibility(NoticeKind.REMINDER, NoticePrivacy.PHONE))
        assertEquals(Notification.VISIBILITY_SECRET, Notices.visibility(NoticeKind.REMINDER, NoticePrivacy.UNSEEN))
        NoticePrivacy.entries.forEach {
            assertEquals(Notification.VISIBILITY_SECRET, Notices.visibility(NoticeKind.PREDICTIVE, it))
            assertEquals(Notification.VISIBILITY_SECRET, Notices.visibility(NoticeKind.RADAR, it))
            NoticeKind.entries.forEach { kind ->
                assertTrue(Notices.visibility(kind, it) != Notification.VISIBILITY_PUBLIC)
            }
        }
    }

    @Test fun theSameKeyAlwaysHasTheSameNumber() {
        assertEquals(notice.id, notice.copy(title = "other").id)
        assertTrue(notice.id >= 0)
    }
}
