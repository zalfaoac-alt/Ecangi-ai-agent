package org.ecangi.agent.iaaa.notice

import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeWordsTest {
    private val codes = listOf("POST_NOTIFICATIONS_DENIED", "NOTIFICATIONS_DISABLED", "REMINDER_CHANNEL_DISABLED",
        "CHANNEL_DISABLED", "NOTIFICATION_SERVICE_UNAVAILABLE", "NOTIFICATION_STATUS_UNAVAILABLE", Notices.OWNER_OFF,
            "missed_phone_off", "subject_done",
        "skipped_stopped", "NOTIFICATION_POST_FAILED:SecurityException")

    @Test fun noCodeNameReachesHim() = speaking("ar") {
        codes.forEach { assertFalse(it, Regex("[A-Za-z_]").containsMatchIn(NoticeWords.reason(it))) }
    }

    @Test fun acceptedByThePhoneIsNeverCalledSeen() = speaking("ar") {
        val row = NoticeLedger.Row("k", NoticeKind.TASKS, 1, "m", NoticeState.POSTED, 1)
        assertEquals("طلب إيجل عرض الإشعار؛ لم يتأكد ظهوره", NoticeWords.state(row))
        assertEquals("قبله الهاتف، ولا يعرف إيجل إن رأيته", NoticeWords.state(row.copy(reason = Notices.PRESENTED)))
        val blocked = NoticeWords.state(row.copy(state = NoticeState.BLOCKED, reason = "CHANNEL_DISABLED"))
        assertTrue(blocked, blocked.contains("مقفل في إعدادات الهاتف"))
        assertEquals(NoticeState.entries.size,
            NoticeState.entries.map { NoticeWords.state(row.copy(state = it)) }.toSet().size)
    }

    @Test fun everyChoiceHasItsOwnName() {
        assertEquals(NoticeSound.entries.size, NoticeSound.entries.map(NoticeWords::sound).toSet().size)
        assertEquals(NoticePrivacy.entries.size, NoticePrivacy.entries.map(NoticeWords::privacy).toSet().size)
    }

    @Test fun aWithdrawnNoticeSaysWhyWhenThatIsKnown() = speaking("ar") {
        val row = NoticeLedger.Row("k", NoticeKind.TASKS, 1, "m", NoticeState.WITHDRAWN, 1)
        assertEquals("سُحب: مضى وقته", NoticeWords.state(row.copy(reason = Notices.EXPIRED)))
        assertEquals("سُحب: أوقفت هذا النوع في إيجل", NoticeWords.state(row.copy(reason = Notices.OWNER_OFF)))
    }
}
