package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationBarTest {
    private fun entry(on: Boolean) = ScheduleStore.Entry("1", false, "2026-12-27T09:00", "دواء", enabled = on)

    @Test fun eagleAsksOnlyWhenAWaitingReminderWouldNotAppear() {
        assertTrue(NotificationBar.needed(listOf(entry(true)), "POST_NOTIFICATIONS_DENIED"))
        assertFalse(NotificationBar.needed(listOf(entry(true)), null))
        assertFalse(NotificationBar.needed(listOf(entry(false)), "NOTIFICATIONS_DISABLED"))
        assertFalse(NotificationBar.needed(emptyList(), "NOTIFICATIONS_DISABLED"))
    }

    @Test fun aSwitchedOffChannelIsOpenedInTheSettingsBecauseAndroidWillNotAsk() {
        assertTrue(NotificationBar.canAsk("POST_NOTIFICATIONS_DENIED", 34))
        assertFalse(NotificationBar.canAsk("POST_NOTIFICATIONS_DENIED", 32))
        assertFalse(NotificationBar.canAsk("REMINDER_CHANNEL_DISABLED", 34))
    }
}
