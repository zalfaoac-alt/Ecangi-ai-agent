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
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.notice.DeliveryHealth
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeGap
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticeLedger
import org.ecangi.agent.iaaa.notice.NoticeLevel
import org.ecangi.agent.iaaa.notice.NoticeOpen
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
    private fun tap(key: String) = NoticeOpen.Tap(key, NoticeLedger.of(app).row(key)!!.token)
    private fun reboot() = ScheduledWorker.Alarm().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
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
        Notices.closed(app, tap(key), NoticeState.OPENED)
        manager.cancel(org.ecangi.agent.iaaa.notice.NoticeIdentity.tag(notice.key), notice.id)
        waitFor { shown() == null }
        assertEquals(NoticeOutcome.REPEATED, Notices.post(app, notice).outcome)
        assertNull(shown())
        assertEquals("news about the same thing replaces it", NoticeOutcome.POSTED,
            Notices.post(app, notice.copy(body = "Other words")).outcome)
        waitFor { shown()?.let { words(it.notification) } == "Other words" }
    }

    @Test fun collidingIntegerIdsKeepDistinctAndroidNotifications() {
        val a = notice.copy(key = "test:Aa", id = "test:Aa".hashCode() and Int.MAX_VALUE)
        val b = notice.copy(key = "test:BB", id = "test:BB".hashCode() and Int.MAX_VALUE)
        assertEquals(a.id, b.id)
        assertEquals(NoticeOutcome.POSTED, Notices.post(app, a).outcome)
        assertEquals(NoticeOutcome.POSTED, Notices.post(app, b).outcome)
        val ai = org.ecangi.agent.iaaa.notice.NoticeIdentity.of(a.key, a.id)
        val bi = org.ecangi.agent.iaaa.notice.NoticeIdentity.of(b.key, b.id)
        waitFor { ai in Notices.showing(app) && bi in Notices.showing(app) }
        manager.cancel(ai.tag, ai.id)
        waitFor { ai !in Notices.showing(app) && bi in Notices.showing(app) }
        assertEquals(NoticeOutcome.POSTED, Notices.post(app, a).outcome)
        waitFor { ai in Notices.showing(app) && bi in Notices.showing(app) }
        Notices.withdraw(app, a.key, a.id)
        waitFor { ai !in Notices.showing(app) && bi in Notices.showing(app) }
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
        // The actual reminder must still be offered by ScheduleStore for safe reconciliation.
        // Use a synthetic due occasion, not an orphan TASK notice with kind changed to REMINDER.
        val store = ScheduledWorker.store(app)
        val scheduled = store.add(false, java.time.LocalDateTime.now().withSecond(0).withNano(0).toString(), "Reminder")
        assertNotNull(store.update(scheduled.id) { it.copy(enabled = false, offer = scheduled.occasion) })
        try {
            val reminder = notice.copy(kind = NoticeKind.REMINDER, body = "Reminder",
                place = NoticePlace.REMINDER, about = scheduled.id, occasion = scheduled.occasion)
            Notices.post(app, reminder)
            waitFor { shown()?.notification?.channelId == "eagle_reminders" }
            hour(12)
            val quietBefore = QuietHours.now(app)
            val localHour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val selected = NoticeSettings.sound(app, notice.kind)
            val result = Notices.post(app, notice.copy(body = "At noon"))
            runCatching { waitFor { shown()?.notification?.channelId == "eagle_long_tasks" } }.onFailure {
                val current = shown()?.notification
                val row = NoticeLedger.of(app).row(key)
                throw AssertionError("NOTICE_NOON_WITNESS localHour=$localHour quiet=$quietBefore choice=$selected " +
                    "outcome=${result.outcome} reason=${result.reason} recorded=${result.recorded} " +
                    "shownChannel=${current?.channelId} noonBody=${current?.let { words(it) } == "At noon"} " +
                    "ledgerKind=${row?.kind} ledgerState=${row?.state}", it)
            }
        } finally {
            // The synthetic reminder is finished; do not leave an offer or schedule an alarm.
            store.update(scheduled.id) { it.copy(enabled = false, offer = "") }
        }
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
        Notices.closed(app, tap(seen.key), NoticeState.OPENED)
        manager.cancelAll()   // what a restart does: no delete intent is sent
        waitFor { manager.activeNotifications.isEmpty() }
        reboot()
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

    /** Everything Android holds of a notice: its words, the locked screen's version and what it carries along. */
    private fun everything(n: Notification): String = listOf(n, n.publicVersion).joinToString {
        val extras = it.extras
        extras.keySet().joinToString { name -> name + "=" + extras.get(name) } + it.tickerText + it.actions.orEmpty()
            .joinToString { action -> action.title }
    }

    /** Dot, NTF-R2: the choice alone, with nothing posted after it. */
    @Test fun aStricterPrivacyChoiceHoldsAtOnceForWhatIsAlreadyShown() {
        Notices.post(app, notice)
        val progress = Notice(NoticeKind.PROGRESS, "test:progress", "Synthetic step", "Synthetic step",
            NoticePlace.BACKGROUND)
        Notices.post(app, progress) { it.addAction(Notification.Action.Builder(null, "Stop", null).build()) }
        waitFor { manager.activeNotifications.size >= 2 }
        assertTrue(everything(shown()!!.notification).contains("Synthetic"))
        NoticeSettings.set(app, NoticePrivacy.WORDLESS)
        waitFor { manager.activeNotifications.none { everything(it.notification).contains("Synthetic") } }
        waitFor { shown() != null }
        assertFalse(everything(shown()!!.notification).contains("Synthetic"))
        assertEquals("it comes back without a sound", "eagle_long_tasks_quiet", shown()!!.notification.channelId)
        NoticeSettings.set(app, NoticePrivacy.UNSEEN)
        waitFor { shown()?.notification?.visibility == Notification.VISIBILITY_SECRET }
        shown()!!.notification.deleteIntent.send()
        waitFor { NoticeLedger.of(app).row(key)?.state == NoticeState.DISMISSED }
        // A kind that adds something of its own cannot say more than he allowed.
        NoticeSettings.set(app, NoticePrivacy.WORDLESS)
        Notices.post(app, progress) { it.setContentTitle("Synthetic").setContentText("Synthetic") }
        waitFor { manager.activeNotifications.any { it.id == progress.id } }
        assertFalse(everything(manager.activeNotifications.first { it.id == progress.id }.notification)
            .contains("Synthetic"))
    }

    /** Dot, NTF-R2. */
    @Test fun switchingAKindOffTakesAwayWhatItIsShowing() {
        Notices.post(app, notice)
        val other = notice.copy(kind = NoticeKind.NEEDS_YOU, key = "test:other", id = notice.id + 1)
        Notices.post(app, other)
        waitFor { manager.activeNotifications.size >= 2 }
        NoticeSettings.set(app, NoticeKind.TASKS, NoticeSound.OFF)
        waitFor { shown() == null }
        val row = NoticeLedger.of(app).row(key)!!
        assertEquals(NoticeState.WITHDRAWN to Notices.OWNER_OFF, row.state to row.reason)
        assertTrue("another kind stays", manager.activeNotifications.any { it.id == other.id })
        reboot()
        assertNull(shown())
    }

    /** Dot, NTF-R1(b): the old notice's own sweep, sent after a newer one took its place. */
    @Test fun aLateSweepOfAnOlderNoticeLeavesTheNewerOneAlone() {
        Notices.post(app, notice)
        waitFor { shown() != null }
        val old = shown()!!.notification.deleteIntent
        Notices.post(app, notice.copy(body = "Newer words"))
        waitFor { shown()?.let { words(it.notification) } == "Newer words" }
        old.send()
        Thread.sleep(1_500)
        val row = NoticeLedger.of(app).row(key)!!
        assertEquals(NoticeState.POSTED to "Newer words", row.state to row.body)
        shown()!!.notification.deleteIntent.send()
        waitFor { NoticeLedger.of(app).row(key)?.state == NoticeState.DISMISSED }
    }

    /** Dot, NTF-R3: near its end it gets only what is left; past it, it does not come back and its words go. */
    @Test fun aNoticeShownAgainAfterARestartDoesNotLiveLonger() {
        val tasks = ScheduledWorker.store(app)
        val scheduled = java.time.LocalDateTime.now().plusMinutes(2).withSecond(0).withNano(0)
        val run = scheduled.minusDays(1).toString()
        val task = tasks.add(true, scheduled.toLocalTime().toString(), "Synthetic daily")
        tasks.update(task.id) { it.copy(lastRun = run, plannedFor = scheduled.toString(), lastStatus = "ok") }
        val news = notice.copy(kind = NoticeKind.DAILY, place = NoticePlace.REMINDER, about = task.id, occasion = run)
        val ledger = NoticeLedger.of(app)
        val now = System.currentTimeMillis()
        fun lost(age: Long) = ledger.put(NoticeLedger.Row(key, news.kind, news.id, "m", NoticeState.POSTED, now - age,
            title = news.title, body = news.body, place = news.place, about = news.about, occasion = run, token = "synthetic"))
        lost(news.kind.life - 120_000)
        reboot()
        waitFor { shown() != null }
        assertTrue(shown()!!.notification.timeoutAfter in 1..120_000)
        manager.cancelAll()
        waitFor { shown() == null }
        lost(news.kind.life + 1)
        reboot()
        assertNull(shown())
        val row = ledger.row(key)!!
        assertEquals(NoticeState.WITHDRAWN to Notices.EXPIRED, row.state to row.reason)
        assertEquals("", row.title + row.body)
        tasks.update(task.id) { it.copy(enabled = false, missed = false) }?.let { ScheduledWorker.plan(app, it) }
    }

    /** Dot, NTF-R4: shown by Android, but the phone's key does not answer: said as it is, then made good. */
    @Test fun aRecordThatCannotBeWrittenIsToldAndRepaired() {
        val real = DeviceKey.get()
        DeviceKey.override = { null }
        try {
            val said = Notices.post(app, notice)
            assertEquals(NoticeOutcome.POSTED to false, said.outcome to said.recorded)
            assertTrue(NoticeGap.since(app) > 0)
            assertEquals("not said twice meanwhile", NoticeOutcome.REPEATED,
                waitFor { shown() != null }.let { Notices.post(app, notice).outcome })
        } finally {
            DeviceKey.override = null
        }
        assertNotNull(real)
        assertTrue(Notices.settle(app))
        assertEquals(0L, NoticeGap.since(app))
        assertEquals(NoticeState.POSTED, NoticeLedger.of(app).all().single { it.key == key }.state)
    }
}
