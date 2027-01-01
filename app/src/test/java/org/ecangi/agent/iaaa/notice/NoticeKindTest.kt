package org.ecangi.agent.iaaa.notice

import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeKindTest {
    @Test fun everyKindHasItsOwnChannelAndALevelThatSaysHowMuchItNeedsHim() {
        assertEquals(NoticeKind.entries.size, NoticeKind.entries.map { it.channel }.toSet().size)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, NoticeLevel.ALERT.importance)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, NoticeLevel.INFO.importance)
        assertEquals(NotificationManager.IMPORTANCE_LOW, NoticeLevel.PROGRESS.importance)
        assertEquals(setOf(NoticeKind.REMINDER, NoticeKind.NEEDS_YOU, NoticeKind.SERVICE, NoticeKind.PROMISES,
            NoticeKind.BACKUP, NoticeKind.WATCH),
            NoticeKind.entries.filter { it.level == NoticeLevel.ALERT }.toSet())
    }

    @Test fun onlyAReminderCannotBeSwitchedOffAndOnlyWhatHeSetHimselfPassesQuietHours() {
        assertFalse(NoticeKind.REMINDER.canBeOff)
        assertTrue(NoticeKind.entries.filter { it != NoticeKind.REMINDER }.all { it.canBeOff })
        assertEquals(setOf(NoticeKind.REMINDER, NoticeKind.DAILY), NoticeKind.entries.filter { it.asked }.toSet())
    }

    @Test fun everyKindHasADifferentName() {
        assertEquals(NoticeKind.entries.size, NoticeKind.entries.map { it.label }.toSet().size)
    }
}
