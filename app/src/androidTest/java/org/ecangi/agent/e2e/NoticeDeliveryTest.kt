package org.ecangi.agent.e2e

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.service.notification.StatusBarNotification
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.QuietHours
import org.ecangi.agent.iaaa.notice.DeliveryHealth
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticeLedger
import org.ecangi.agent.iaaa.notice.NoticeLevel
import org.ecangi.agent.iaaa.notice.NoticeOutcome
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.NoticePrivacy
import org.ecangi.agent.iaaa.notice.NoticeSettings
import org.ecangi.agent.iaaa.notice.NoticeSound
import org.ecangi.agent.iaaa.notice.NoticeState
import org.ecangi.agent.iaaa.notice.Notices
import org.ecangi.agent.iaaa.schedule.ScheduledWorker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneOffset
import java.util.TimeZone

/** NTF on a real Android: what the phone itself holds after Eagle speaks. Synthetic notices only. */
@RunWith(AndroidJUnit4::class)
class NoticeDeliveryTest : InstrumentationBase() {
    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val zone = TimeZone.getDefault()
    private val key = "test:notice"
    private val notice = Notice(NoticeKind.TASKS, key, "Synthetic title", "Synthetic words", NoticePlace.TASK, "t1",
        occasion = System.nanoTime().toString())   // the record remembers what an earlier test said

    @Before fun start() = reset()

    @After fun reset() {
        TimeZone.setDefault(zone)
        QuietHours.set(app, 0)
        app.getSharedPreferences("eagle_notices", Context.MODE_PRIVATE).edit().clear().commit()
        manager.cancelAll()
        waitFor { manager.activeNotifications.isEmpty() }
        NoticeLedger.of(app).all().forEach { Notices.withdraw(app, it.key, it.id) }
    }

    private fun waitFor(what: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!what() && System.currentTimeMillis() < end) Thread.sleep(100)
        assertTrue(what())
    }

    private fun shown(): StatusBarNotification? = manager.activeNotifications.firstOrNull { it.id == notice.id }
    private fun words(n: Notification) = n.extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    /** NTF-01, NTF-11. */
    @Test fun alertsAndInformationHaveTheirOwnChannelsGroupsAndImportance() {
        // Android remembers a closed channel even after it is deleted: two are closed on purpose by other tests.
        NoticeKind.entries.filter { it != NoticeKind.MORNING && it != NoticeKind.OVERNIGHT }.forEach { kind ->
            val channel = manager.getNotificationChannel(Notices.channel(app, kind))
            assertEquals(kind.name, kind.level.importance, channel.importance)
            val group = if (kind.level == NoticeLevel.ALERT) "eagle_alerts" else "eagle_information"
            assertEquals(kind.name, group, channel.group)
        }
    }

    /** NTF-03. */
    @Test fun theSameNoticeIsNotSaidTwiceAlsoAfterHeOpenedIt() {
        assertEquals(NoticeOutcome.POSTED, Notices.post(app, notice).outcome)
        waitFor { shown() != null }
        val first = shown()!!.postTime
        assertEquals(NoticeOutcome.REPEATED, Notices.post(app, notice).outcome)
        assertEquals(first, shown()!!.postTime)
        Notices.closed(app, key, NoticeState.OPENED)
        manager.cancel(notice.id)
        waitFor { shown() == null }
        assertEquals(NoticeOutcome.REPEATED, Notices.post(app, notice).outcome)
        assertNull(shown())
        assertEquals("news about the same thing replaces it", NoticeOutcome.POSTED,
            Notices.post(app, notice.copy(body = "Other words")).outcome)
        waitFor { shown()?.let { words(it.notification) } == "Other words" }
    }

    /** NTF-02. */
    @Test fun hisChoiceSilencesOrStopsAKindAndIsWrittenDown() {
        NoticeSettings.set(app, NoticeKind.TASKS, NoticeSound.OFF)
        assertEquals(NoticeOutcome.OFF, Notices.post(app, notice).outcome)
        assertNull(shown())
        assertEquals(NoticeState.OFF, NoticeLedger.of(app).row(key)?.state)
        NoticeSettings.set(app, NoticeKind.TASKS, NoticeSound.SILENT)
        assertEquals(NoticeOutcome.POSTED, Notices.post(app, notice).outcome)
        waitFor { shown() != null }
        val used = manager.getNotificationChannel(shown()!!.notification.channelId)
        assertEquals("eagle_long_tasks_quiet", used.id)
        assertEquals(NotificationManager.IMPORTANCE_LOW, used.importance)
    }

    /** NTF-04, NTF-06. */
    @Test fun quietHoursFollowTheLocalHourAndNeverSilenceHisReminder() {
        val now = Instant.now().atOffset(ZoneOffset.UTC).hour
        fun hour(h: Int) = TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.ofHours((h - now + 36) % 24 - 12)))
        QuietHours.set(app, 1)
        hour(2)
        Notices.post(app, notice)
        waitFor { shown()?.notification?.channelId == "eagle_long_tasks_quiet" }
        val reminder = notice.copy(kind = NoticeKind.REMINDER, body = "Reminder")
        Notices.post(app, reminder)
        waitFor { shown()?.notification?.channelId == "eagle_reminders" }
        hour(12)
        Notices.post(app, notice.copy(body = "At noon"))
        waitFor { shown()?.notification?.channelId == "eagle_long_tasks" }
    }

    /** NTF-08. */
    @Test fun theLockScreenShowsOnlyWhatHeChose() {
        Notices.post(app, notice)
        waitFor { shown() != null }
        val usual = shown()!!.notification
        assertEquals(Notification.VISIBILITY_PRIVATE, usual.visibility)
        assertFalse(usual.publicVersion.extras.toString().contains("Synthetic"))
        assertFalse(words(usual.publicVersion).contains("Synthetic"))
        NoticeSettings.set(app, NoticePrivacy.WORDLESS)
        Notices.post(app, notice.copy(body = "Synthetic two"))
        waitFor { shown()?.let { !words(it.notification).contains("Synthetic") } == true }
        val wordless = shown()!!.notification.extras
        listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT).forEach {
            assertFalse(it, wordless.getCharSequence(it).toString().contains("Synthetic"))
        }
        NoticeSettings.set(app, NoticePrivacy.UNSEEN)
        Notices.post(app, notice.copy(body = "Synthetic three"))
        waitFor { shown()?.notification?.visibility == Notification.VISIBILITY_SECRET }
    }

    /** NTF-13, NTF-14: Android keeps no notice over a restart; the boot signal brings back what he had not seen. */
    @Test fun aRestartBringsBackWhatHeHadNotSeenAndNothingElse() {
        Notices.post(app, notice)
        val seen = notice.copy(key = "test:seen", id = notice.id + 1)
        Notices.post(app, seen)
        waitFor { manager.activeNotifications.size >= 2 }
        Notices.closed(app, seen.key, NoticeState.OPENED)
        manager.cancelAll()   // what a restart does: no delete intent is sent
        waitFor { manager.activeNotifications.isEmpty() }
        ScheduledWorker.Alarm().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        waitFor { shown() != null }
        val back = shown()!!.notification
        assertEquals("Synthetic words", words(back))
        assertEquals("it does not ring again", "eagle_long_tasks_quiet", back.channelId)
        assertTrue(manager.activeNotifications.none { it.id == seen.id })
    }

    /** NTF-09, NTF-12. */
    @Test fun aWithdrawnNoticeLeavesTheScreenAndItsWordsLeaveTheRecord() {
        Notices.post(app, notice)
        waitFor { shown() != null }
        Notices.withdraw(app, key)
        waitFor { shown() == null }
        val row = NoticeLedger.of(app).row(key)!!
        assertEquals(NoticeState.WITHDRAWN, row.state)
        assertEquals("", row.title + row.body)
    }

    @Test fun sweepingANoticeAwayIsRemembered() {
        Notices.post(app, notice)
        waitFor { shown() != null }
        shown()!!.notification.deleteIntent.send()
        waitFor { NoticeLedger.of(app).row(key)?.state == NoticeState.DISMISSED }
    }

    /** NTF-15: a switch he turned off in the phone's settings is reported as it is. */
    @Test fun aClosedChannelIsReportedAndNeverCountedAsDelivered() {
        manager.deleteNotificationChannel("eagle_overnight")
        manager.createNotificationChannel(
            NotificationChannel("eagle_overnight", "x", NotificationManager.IMPORTANCE_NONE))
        try {
            val result = Notices.post(app, notice.copy(kind = NoticeKind.OVERNIGHT))
            assertEquals(NoticeOutcome.BLOCKED to "CHANNEL_DISABLED", result.outcome to result.reason)
            assertFalse(result.delivered)
            assertNull(shown())
            assertEquals(NoticeState.BLOCKED, NoticeLedger.of(app).row(key)?.state)
            val limit = DeliveryHealth.limits(DeliveryHealth.read(app)).single { it.channel == "eagle_overnight" }
            assertEquals(DeliveryHealth.Fix.CHANNEL, limit.fix)
            assertNotNull(DeliveryHealth.page(app, limit).resolveActivity(app.packageManager))
        } finally {
            manager.deleteNotificationChannel("eagle_overnight")
        }
    }
}
