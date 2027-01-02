package org.ecangi.agent.iaaa.schedule

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/**
 * EAG-022 on a real emulator, read from Android itself (dumpsys alarm), not from Eagle's own records:
 * the alarm is registered at the right instant, re-planned when the time zone changes, actually delivered while
 * the phone is in Doze, and a cancelled entry's late alarm or late job does nothing. Synthetic reminders only;
 * no message is sent anywhere (a one-time reminder only shows a local notification).
 */
@RunWith(AndroidJUnit4::class)
class ScheduleDeliveryAndroidTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val created = mutableListOf<String>()
    private val zone: TimeZone = TimeZone.getDefault()

    private fun shell(cmd: String): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    /**
     * The wake-up instants (epoch ms) of THIS app's alarms, read from the header line Android prints for each alarm:
     * "Alarm{<id> type 0 origWhen <ms> whenElapsed <n> <package>}" (type 0 = RTC_WAKEUP). Before Android 12 the word is "when".
     */
    private fun ourAlarms(): Set<Long> {
        val header = Regex("Alarm\\{\\S+ type 0 (?:origWhen|when) (\\d+) [^}]*\\b" + Regex.escape(ctx.packageName) + "\\}")
        val dump = shell("dumpsys alarm")
        return header.findAll(dump).map { it.groupValues[1].toLong() }.toSet()
            .also { android.util.Log.i("EAGLE_ALARM_DUMP", "${ctx.packageName} RTC_WAKEUP origWhen=$it") }
    }

    private fun millis(at: LocalDateTime, zone: ZoneId) = at.atZone(zone).toInstant().toEpochMilli()

    private fun entry(at: LocalDateTime, daily: Boolean = false): ScheduleStore.Entry {
        val time = if (daily) at.toLocalTime().toString().take(5) else at.toString().take(16)
        return ScheduledWorker.store(ctx).add(daily, time, "EAG-022 synthetic reminder ${at.second}").also { created += it.id }
    }

    /** A real daily worker is fenced to a due, explicitly planned occasion. No future or anonymous work. */
    private fun dueDaily(): Pair<ScheduleStore.Entry, String> {
        val at = LocalDateTime.now().minusMinutes(1).withSecond(0).withNano(0)
        val daily = entry(at, daily = true)
        val planned = ScheduledWorker.store(ctx).update(daily.id) { it.copy(plannedFor = at.toString()) }!!
        return planned to at.toString()
    }

    private fun dailyWorker(daily: ScheduleStore.Entry, occasion: String) =
        TestListenableWorkerBuilder<ScheduledWorker>(ctx)
            .setInputData(workDataOf("schedule_id" to daily.id, "schedule_occasion" to occasion)).build()

    private var idleWasDisabled = false

    @After fun cleanUp() {
        TimeZone.setDefault(zone)
        runCatching { shell("dumpsys deviceidle unforce"); shell("dumpsys battery reset") }
        if (idleWasDisabled) runCatching { shell("dumpsys deviceidle disable") }
        val store = ScheduledWorker.store(ctx)
        // Switched off, alarm cancelled, and no "missed reminder" left to show in later tests' chat.
        created.forEach { id ->
            store.update(id) { it.copy(enabled = false, missed = false) }?.let { ScheduledWorker.plan(ctx, it) }
            ctx.getSystemService(NotificationManager::class.java).cancel(id.hashCode() and Int.MAX_VALUE)
        }
    }

    @Test fun exactAlarmsAreGrantedOnTheseAndroidVersionsAndTheEntryIsPlannedAtItsInstant() {
        if (Build.VERSION.SDK_INT >= 31)   // before Android 12 every app may set an exact alarm
            assertTrue("USE_EXACT_ALARM grants exact alarms on Android 13+", ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms())
        val at = LocalDateTime.now().plusHours(3).withSecond(0).withNano(0)
        val e = entry(at)
        ScheduledWorker.plan(ctx, e)
        assertTrue("registered in Android at the exact instant", millis(at, ZoneId.systemDefault()) in ourAlarms())
        val evidence = ScheduleStore.encode(ScheduledWorker.store(ctx).get(e.id)!!)
        assertEquals("exact", evidence.optString("alarmRegistration"))
        assertTrue(evidence.optString("alarmRegisteredAt").isNotBlank())
    }

    @Test fun aTimeZoneChangeReplansTheAlarmAtTheSameLocalTime() {
        // Run 53235881071 began at 3:00 sharp, and an alarm another test had left stood at 8:00 too: a time nobody holds.
        val held = ourAlarms()
        val at = generateSequence(LocalDateTime.now().plusHours(5).withSecond(0).withNano(0)) { it.plusMinutes(1) }
            .first { millis(it, ZoneId.systemDefault()) !in held }
        ScheduledWorker.plan(ctx, entry(at))
        val before = millis(at, ZoneId.systemDefault())
        assertTrue(before in ourAlarms())
        val other = if (zone.id == "Asia/Tokyo") "America/New_York" else "Asia/Tokyo"
        TimeZone.setDefault(TimeZone.getTimeZone(other))   // what Android does in the app process on a zone change
        ScheduledWorker.Alarm().onReceive(ctx, Intent(Intent.ACTION_TIMEZONE_CHANGED))
        val after = ourAlarms()
        val replanned = millis(at, ZoneId.of(other))
        assertTrue("the instant really moved", replanned != before)
        assertTrue("re-planned at the same local time in the new zone: $after", replanned in after)
        assertFalse("the old instant was replaced, not left beside it: $after", before in after)
    }

    /** Dot, NTF-06: the morning note too is aimed again at eight in the new zone, as Android's queue itself holds it. */
    @Test fun aTimeZoneChangeAimsTheMorningNoteAtEightInTheNewZone() {
        val works = WorkManager.getInstance(ctx)
        fun aim(): Long? = works.getWorkInfosForUniqueWork("eagle-morning-note").get()
            .firstOrNull { it.state == androidx.work.WorkInfo.State.ENQUEUED }?.nextScheduleTimeMillis
        listOf("Asia/Tokyo", "America/New_York").forEach { name ->
            TimeZone.setDefault(TimeZone.getTimeZone(name))
            ScheduledWorker.Alarm().onReceive(ctx, Intent(Intent.ACTION_TIMEZONE_CHANGED))
            val now = LocalDateTime.now()
            val eight = now.toLocalDate().atTime(8, 0).let { if (it.isAfter(now)) it else it.plusDays(1) }
            val wanted = millis(eight, ZoneId.of(name))
            val end = System.currentTimeMillis() + 10_000
            fun near() = aim()?.let { kotlin.math.abs(it - wanted) <= 120_000 } == true
            while (!near() && System.currentTimeMillis() < end) Thread.sleep(200)
            assertTrue("$name: wanted $wanted, was ${aim()}", near())
        }
        TimeZone.setDefault(zone)
        org.ecangi.agent.iaaa.cognitive.Proactive.schedule(ctx)
    }

    @Test fun aReminderIsDeliveredByAndroidWhileThePhoneIsInDoze() {
        if (Build.VERSION.SDK_INT >= 33) shell("pm grant ${ctx.packageName} android.permission.POST_NOTIFICATIONS")
        val at = LocalDateTime.now().plusMinutes(1).withSecond(0).withNano(0).let { if (it.isBefore(LocalDateTime.now().plusSeconds(20))) it.plusMinutes(1) else it }
        val e = entry(at)
        ScheduledWorker.plan(ctx, e)
        assertTrue("Android registered the exact wake-up before Doze",
            millis(at, ZoneId.systemDefault()) in ourAlarms())
        idleWasDisabled = shell("dumpsys deviceidle enabled deep").trim() == "0"
        shell("dumpsys deviceidle enable")
        shell("dumpsys battery unplug")
        val idle = shell("dumpsys deviceidle force-idle")
        android.util.Log.i("EAGLE_ALARM_DUMP", "force-idle: $idle")
        val deepState = shell("dumpsys deviceidle get deep").trim()
        android.util.Log.i("EAGLE_ALARM_DUMP", "deep state after force-idle: $deepState")
        assertEquals("the phone is really in deep Doze", "IDLE", deepState)
        val deadline = System.currentTimeMillis() + 150_000
        android.util.Log.i("EAGLE_ALARM_DUMP", "awaiting alarm target=${millis(at, ZoneId.systemDefault())} deadline=$deadline")
        var fired: ScheduleStore.Entry? = null
        while (System.currentTimeMillis() < deadline) {
            fired = ScheduledWorker.store(ctx).get(e.id)?.takeIf { !it.enabled && it.lastRun.isNotEmpty() }
            if (fired != null) break
            Thread.sleep(2_000)
        }
        android.util.Log.i("EAGLE_ALARM_DUMP", "alarm wait finished: fired=${fired != null}")
        assertTrue("Android delivered the alarm in Doze and the reminder ran (state: ${ScheduledWorker.store(ctx).get(e.id)})", fired != null)
        assertTrue("it ran at or after its minute", LocalDateTime.parse(fired!!.lastRun) >= at.withSecond(0))
        val evidence = ScheduleStore.encode(fired!!)
        assertTrue("alarm reception timestamp recorded", evidence.optString("alarmReceivedAt").isNotBlank())
        assertEquals("alarm", evidence.optString("deliveryPath"))
        assertEquals("notification_post_requested", fired!!.lastStatus)
        assertFalse("not marked missed", fired!!.missed)
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val notificationId = e.id.hashCode() and Int.MAX_VALUE
        while (System.currentTimeMillis() < deadline &&
            manager.activeNotifications.none { it.id == notificationId && it.notification.channelId == "eagle_reminders" }) Thread.sleep(250)
        assertTrue("Android actually holds this reminder notification",
            manager.activeNotifications.any { it.id == notificationId && it.notification.channelId == "eagle_reminders" })
        assertTrue("normal one-time delivery did not depend on WorkManager",
            WorkManager.getInstance(ctx).getWorkInfosForUniqueWork("eagle-schedule-run-${e.id}").get().isEmpty())
    }

    @Test fun aCancelledEntrysLateAlarmOrLateJobDoesNothing() = runBlocking<Unit> {
        val at = LocalDateTime.now().plusHours(2).withSecond(0).withNano(0)
        val daily = entry(at, daily = true)
        ScheduledWorker.plan(ctx, daily)
        assertTrue("planned before the cancellation", millis(ScheduleStore.nextDaily(LocalDateTime.now(), at.toLocalTime()), ZoneId.systemDefault()) in ourAlarms())
        val off = ScheduledWorker.store(ctx).update(daily.id) { it.copy(enabled = false) }!!
        ScheduledWorker.plan(ctx, off)
        val planned = millis(ScheduleStore.nextDaily(LocalDateTime.now(), at.toLocalTime()), ZoneId.systemDefault())
        assertFalse("cancelled in Android", planned in ourAlarms())
        // A late alarm (delivered after the cancellation) enqueues nothing.
        ScheduledWorker.Alarm().onReceive(ctx, Intent(ctx, ScheduledWorker.Alarm::class.java).putExtra("schedule_id", daily.id))
        val queued = WorkManager.getInstance(ctx).getWorkInfosForUniqueWork("eagle-schedule-run-${daily.id}").get()
        assertTrue("no job for a cancelled entry: $queued", queued.isEmpty())
        // A late job (queued before the cancellation) runs nothing and records nothing.
        val worker = TestListenableWorkerBuilder<ScheduledWorker>(ctx).setInputData(workDataOf("schedule_id" to daily.id)).build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        val after = ScheduledWorker.store(ctx).get(daily.id)!!
        assertEquals("", after.lastRun); assertEquals("", after.lastResult)
    }

    @Test fun permissionBlockedDeliveryPersistsItsCauseAndDoesNotPost() {
        assumeTrue("the permission exists since Android 13", Build.VERSION.SDK_INT >= 33)
        val e = entry(LocalDateTime.now().minusMinutes(1))
        val denied = object : ContextWrapper(ctx) {
            override fun checkSelfPermission(permission: String): Int =
                if (permission == android.Manifest.permission.POST_NOTIFICATIONS) PackageManager.PERMISSION_DENIED
                else super.checkSelfPermission(permission)
        }
        ScheduledWorker.remind(denied, e)
        val after = ScheduledWorker.store(ctx).get(e.id)!!
        assertFalse(after.enabled)
        assertTrue(after.missed)
        assertEquals("not_shown", after.lastStatus)
        assertEquals("POST_NOTIFICATIONS_DENIED", after.lastResult)
        assertTrue(ScheduledWorker.missedLine(after).contains("POST_NOTIFICATIONS_DENIED"))
        assertFalse(ctx.getSystemService(NotificationManager::class.java).activeNotifications.any {
            it.id == (e.id.hashCode() and Int.MAX_VALUE)
        })
    }
    @Test fun auditOriginInWorkerInputPreventsReminderDeliveryAfterContextLoss() = runBlocking {
        val due = entry(LocalDateTime.now().minusMinutes(1))
        val session = org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary.Session()
        val audit = TestListenableWorkerBuilder<ScheduledWorker>(ctx).setInputData(workDataOf(
            "schedule_id" to due.id, org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary.AUDIT_ID to session.auditId)).build()
        assertEquals(ListenableWorker.Result.failure(workDataOf("code" to "SELFCHECK_EFFECT_BLOCKED")), audit.doWork())
        assertEquals(due, ScheduledWorker.store(ctx).get(due.id))
        assertFalse(ctx.getSystemService(NotificationManager::class.java).activeNotifications.any {
            it.id == (due.id.hashCode() and Int.MAX_VALUE)
        })
    }

    @Test fun aDailyRunNeverAsksTheModelWhileItsModuleIsOff() = runBlocking<Unit> {
        var asked = 0
        val registry = org.ecangi.agent.iaaa.modules.ModuleRegistry.forApp(ctx)
        val was = registry.isEnabled(ScheduleModule.ID)
        org.ecangi.agent.iaaa.screen.ScreenPolicy.resume(byOwner = true)
        org.ecangi.agent.iaaa.ModelProviderFactory.modelOverride = { object : org.ecangi.agent.iaaa.LLMProvider {
            override suspend fun complete(messages: org.json.JSONArray, tools: org.json.JSONArray, toolChoice: String):
                org.ecangi.agent.iaaa.ModelTurn { asked++; return org.ecangi.agent.iaaa.ModelTurn("synthetic brief") }
        } }
        try {
            assertTrue(registry.setEnabled(ScheduleModule.ID, true))
            assertTrue(registry.setEnabled(ScheduleModule.ID, false))
            val (daily, occasion) = dueDaily()
            assertEquals(ListenableWorker.Result.success(), dailyWorker(daily, occasion).doWork())
            assertEquals("no model call, so no cost", 0, asked)
            assertEquals(DailyWork.SKIPPED_OFF, ScheduledWorker.store(ctx).get(daily.id)!!.lastStatus)
            assertTrue("the next day stays planned", ourAlarms().isNotEmpty())
            assertTrue(registry.setEnabled(ScheduleModule.ID, true))
            assertEquals(ListenableWorker.Result.success(), dailyWorker(daily, occasion).doWork())
            assertEquals("an already settled occasion is never replayed", 0, asked)
            val (next, due) = dueDaily()
            assertEquals(ListenableWorker.Result.success(), dailyWorker(next, due).doWork())
            assertTrue("on again: a newly due task runs", asked > 0)
        } finally {
            org.ecangi.agent.iaaa.ModelProviderFactory.modelOverride = null
            registry.setEnabled(ScheduleModule.ID, was)
        }
    }

    /** Dot, THIRD-02: cancelled during the first answer; also when it is switched on again before the answer comes. */
    @Test fun aDailyTaskCancelledWhileItRunsAsksNoMoreAndShowsNothing() = runBlocking<Unit> {
        val registry = org.ecangi.agent.iaaa.modules.ModuleRegistry.forApp(ctx)
        val was = registry.isEnabled(ScheduleModule.ID)
        org.ecangi.agent.iaaa.screen.ScreenPolicy.resume(byOwner = true)
        assertTrue(registry.setEnabled(ScheduleModule.ID, true))
        val store = ScheduledWorker.store(ctx)
        try {
            for (again in listOf(false, true)) {
                val (daily, occasion) = dueDaily()
                store.update(daily.id) { it.copy(lastResult = "yesterday") }
                var asked = 0
                org.ecangi.agent.iaaa.ModelProviderFactory.modelOverride = { object : org.ecangi.agent.iaaa.LLMProvider {
                    override suspend fun complete(messages: org.json.JSONArray, tools: org.json.JSONArray,
                        toolChoice: String): org.ecangi.agent.iaaa.ModelTurn {
                        asked++
                        ReminderActions.turn(ctx, daily.id, false)
                        if (again) ReminderActions.turn(ctx, daily.id, true)
                        return org.ecangi.agent.iaaa.ModelTurn("synthetic late answer")
                    }
                } }
                assertEquals(ListenableWorker.Result.success(), dailyWorker(daily, occasion).doWork())
                assertEquals("nothing is asked after the cancellation", 1, asked)
                val after = store.get(daily.id)!!
                assertEquals(again, after.enabled)
                assertEquals(listOf("yesterday", ""), listOf(after.lastResult, after.lastRun))
                assertFalse(ctx.getSystemService(NotificationManager::class.java).activeNotifications.any {
                    it.id == ReminderActions.noticeId(daily.id)
                })
            }
        } finally {
            org.ecangi.agent.iaaa.ModelProviderFactory.modelOverride = null
            registry.setEnabled(ScheduleModule.ID, was)
        }
    }

    /** Dot, THIRD-02: the run that waits or works in Android's queue goes with the task. */
    @Test fun cancellingATaskCancelsItsQueuedRun() {
        val daily = entry(LocalDateTime.now().plusHours(2), daily = true)
        val name = "eagle-schedule-run-${daily.id}"
        val works = WorkManager.getInstance(ctx)
        works.enqueueUniqueWork(name, androidx.work.ExistingWorkPolicy.KEEP,
            androidx.work.OneTimeWorkRequestBuilder<ScheduledWorker>().setInitialDelay(1, java.util.concurrent.TimeUnit.HOURS)
                .setInputData(workDataOf("schedule_id" to daily.id)).build()).result.get()
        ReminderActions.turn(ctx, daily.id, false)
        val end = System.currentTimeMillis() + 10_000
        fun state() = works.getWorkInfosForUniqueWork(name).get().single().state
        while (state() != androidx.work.WorkInfo.State.CANCELLED && System.currentTimeMillis() < end) Thread.sleep(100)
        assertEquals(androidx.work.WorkInfo.State.CANCELLED, state())
    }
}
