package org.ecangi.agent.e2e

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.notice.NoticeLedger
import org.ecangi.agent.iaaa.notice.NoticeState
import org.ecangi.agent.iaaa.notice.Notices
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.ecangi.agent.iaaa.projects.ProjectTools
import org.ecangi.agent.iaaa.schedule.DailyCatchUp
import org.ecangi.agent.iaaa.schedule.ReminderActions
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.ecangi.agent.iaaa.schedule.ScheduledWorker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** NTF-05, 09, 10, 12, 14: a reminder's life on a real Android, through its real alarm receiver. Synthetic only. */
@RunWith(AndroidJUnit4::class)
class ReminderLifeTest : InstrumentationBase() {
    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val store = ScheduledWorker.store(app)
    private val before = store.all().map { it.id }.toSet()
    private val now = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)

    @After fun clean() {
        store.all().filter { it.id !in before }.forEach { e ->
            store.update(e.id) { it.copy(enabled = false, missed = false) }?.let { ScheduledWorker.plan(app, it) }
            Notices.withdraw(app, ReminderActions.key(e.id), ReminderActions.noticeId(e.id))
        }
    }

    private fun waitFor(what: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!what() && System.currentTimeMillis() < end) Thread.sleep(100)
        assertTrue(what())
    }

    private fun ring(e: ScheduleStore.Entry) = ScheduledWorker.Alarm().onReceive(app,
        Intent(app, ScheduledWorker.Alarm::class.java).putExtra("schedule_id", e.id))
    private fun shown(e: ScheduleStore.Entry) =
        manager.activeNotifications.firstOrNull { it.id == ReminderActions.noticeId(e.id) }

    @Test fun aRepeatingReminderRingsAndIsPlannedForItsNextDay() {
        val e = store.add(false, now.toString(), "Synthetic medicine", tie = ScheduleStore.Tie("FREQ=DAILY"))
        ring(e)
        waitFor { shown(e) != null }
        val after = store.get(e.id)!!
        assertTrue(after.enabled)
        assertEquals(now.plusDays(1).toString(), after.time)
        assertEquals("exact", after.alarmRegistration)
    }

    @Test fun aReminderOfSomethingDoneDoesNotRingAndLeavesTheScreen() {
        val projects = ProjectTools.store(app)
        val project = projects.create("Synthetic ${System.nanoTime() % 1000}", "Synthetic objective")
        val action = projects.addEntry(project.id, "action", "Synthetic call")!!
        val first = store.add(false, now.toString(), "Synthetic call",
            tie = ScheduleStore.Tie(about = "action:${action.id}"))
        ring(first)
        waitFor { shown(first) != null }
        val second = store.add(false, now.plusHours(1).toString(), "Synthetic call",
            tie = ScheduleStore.Tie(about = "action:${action.id}"))
        ScheduledWorker.plan(app, second)
        projects.markAction(project.id, action.id, ProjectStore.ActionState.EXECUTED)
        waitFor { shown(first) == null && store.get(second.id)?.enabled == false }   // without anyone asking
        assertEquals("subject_done", store.get(second.id)!!.lastStatus)
        projects.setStatus(project.id, ProjectStore.Status.CLOSED)
    }

    @Test fun hisButtonPostponesItWithoutTouchingTheSeries() {
        val e = store.add(false, now.toString(), "Synthetic", tie = ScheduleStore.Tie("FREQ=DAILY"))
        ring(e)
        waitFor { shown(e) != null }
        assertEquals(ReminderActions.CHOICES.size, shown(e)!!.notification.actions.size)
        shown(e)!!.notification.actions[0].actionIntent.send()
        waitFor { shown(e) == null && store.all().any { it.id !in before && it.id != e.id } }
        val later = store.all().single { it.id !in before && it.id != e.id }
        assertTrue(LocalDateTime.parse(later.time) >= now.plusMinutes(10))
        assertEquals("", later.repeat)
        assertEquals(now.plusDays(1).toString(), store.get(e.id)!!.time)
    }

    @Test fun aWaitingReminderCanBePutOffCancelledAndTakenBack() {
        val e = store.add(false, now.plusHours(2).toString(), "Synthetic", tie = ScheduleStore.Tie())
        ScheduledWorker.plan(app, e)
        ReminderActions.postpone(app, e.id, 60)
        assertEquals(now.plusHours(3).toString(), store.get(e.id)!!.time)
        ReminderActions.turn(app, e.id, false)
        assertFalse(store.get(e.id)!!.enabled)
        ReminderActions.turn(app, e.id, true)
        assertTrue(store.get(e.id)!!.enabled)
        assertEquals("exact", store.get(e.id)!!.alarmRegistration)
    }

    @Test fun aReminderWhoseHourPassedWithThePhoneOffComesLateAndSaysSo() {
        val due = now.minusHours(4)
        val e = store.add(false, due.toString(), "Synthetic late", tie = ScheduleStore.Tie())
        ScheduledWorker.Alarm().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        waitFor { shown(e) != null }
        val title = shown(e)!!.notification.extras.getCharSequence("android.title").toString()
        assertTrue(title, title.contains(due.year.toString()))
        assertNotNull(shown(e))
    }

    @Test fun aDailyTaskLostToAPhoneThatWasOffIsSaidNotHidden() {
        val e = store.add(true, now.minusHours(5).toLocalTime().toString().take(5), "Synthetic daily")
        store.update(e.id) { it.copy(plannedFor = now.minusHours(5).toString()) }
        ScheduledWorker.Alarm().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        val after = store.get(e.id)!!
        assertEquals(DailyCatchUp.LOST, after.lastStatus)
        assertTrue(after.missed && after.enabled)
    }

    private fun row(e: ScheduleStore.Entry) = NoticeLedger.of(app).row(ReminderActions.key(e.id))
    private fun late(e: ScheduleStore.Entry) = TestListenableWorkerBuilder<ScheduledWorker>(app).setInputData(
        workDataOf("schedule_id" to e.id, "schedule_occasion" to e.occasion)).build()

    /** Dot, NTF-R1(a): the same alarm again, by each of the ways it can come. */
    @Test fun aLateDuplicateDoesNotRingTomorrowsOccasionToday() = runBlocking<Unit> {
        val e = store.add(false, now.toString(), "Synthetic medicine", tie = ScheduleStore.Tie("FREQ=DAILY"))
        ring(e)
        waitFor { shown(e) != null }
        val first = row(e)!!.token
        ScheduledWorker.remind(app, e)   // the entry as it was before it moved on
        ring(e)
        ScheduledWorker.Alarm().onReceive(app, Intent(app, ScheduledWorker.Alarm::class.java)
            .putExtra("schedule_id", e.id).putExtra("schedule_occasion", e.occasion))
        assertEquals(ListenableWorker.Result.success(), late(e).doWork())
        assertEquals("said once", first, row(e)!!.token)
        val after = store.get(e.id)!!
        assertTrue(after.enabled)
        assertEquals(now.plusDays(1).toString(), after.time)
        assertEquals("exact", after.alarmRegistration)
    }

    @Test fun aLateAlarmOfAChangedOrCancelledReminderIsSilent() = runBlocking<Unit> {
        val moved = store.add(false, now.toString(), "Synthetic moved")
        ReminderActions.postpone(app, moved.id, 60)
        ScheduledWorker.remind(app, moved)
        assertEquals(ListenableWorker.Result.success(), late(moved).doWork())
        val off = store.add(false, now.toString(), "Synthetic off")
        ReminderActions.turn(app, off.id, false)
        ScheduledWorker.remind(app, off)
        assertTrue(row(moved) == null && row(off) == null && shown(moved) == null && shown(off) == null)
        assertTrue("it still waits for its new hour", store.get(moved.id)!!.enabled)
    }

    /** Dot, NTF-R1(b): the same button twice, and a button left from an older notice. */
    @Test fun aButtonPostponesItsOwnOccasionOnceAndNoOther() {
        val e = store.add(false, now.minusDays(1).toString(), "Synthetic", tie = ScheduleStore.Tie("FREQ=DAILY"))
        fun added() = store.all().filter { it.id !in before && it.id != e.id }
        ring(e)
        waitFor { shown(e) != null }
        val old = shown(e)!!.notification.actions[0].actionIntent
        store.update(e.id) { it.copy(time = now.toString()) }   // its next hour has come
        ring(e)
        waitFor { row(e)?.occasion == now.toString() && shown(e) != null }
        old.send()
        Thread.sleep(1_500)
        assertTrue(added().isEmpty())
        assertEquals(NoticeState.POSTED, row(e)!!.state)
        val button = shown(e)!!.notification.actions[0].actionIntent
        button.send()
        waitFor { shown(e) == null && added().size == 1 }
        button.send()
        Thread.sleep(1_500)
        assertEquals(1, added().size)
    }

    /** Dot, NTF-R3: it rang once, the phone went off, and what it is about was done before the notice came back. */
    @Test fun aRestartDoesNotBringBackAReminderWhoseSubjectIsDone() {
        val projects = ProjectTools.store(app)
        val project = projects.create("Synthetic ${System.nanoTime() % 1000}", "Synthetic objective")
        val action = projects.addEntry(project.id, "action", "Synthetic call")!!
        val e = store.add(false, now.toString(), "Synthetic call",
            tie = ScheduleStore.Tie(about = "action:${action.id}"))
        ring(e)
        waitFor { shown(e) != null }
        assertFalse(store.get(e.id)!!.enabled)
        manager.cancel(org.ecangi.agent.iaaa.notice.NoticeIdentity.tag(ReminderActions.key(e.id)), ReminderActions.noticeId(e.id))   // what a restart does
        waitFor { shown(e) == null }
        ScheduledWorker.Alarm().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        waitFor { shown(e) != null }   // still to be done: it comes back
        manager.cancel(org.ecangi.agent.iaaa.notice.NoticeIdentity.tag(ReminderActions.key(e.id)), ReminderActions.noticeId(e.id))
        waitFor { shown(e) == null }
        projects.markAction(project.id, action.id, ProjectStore.ActionState.EXECUTED)
        ScheduledWorker.Alarm().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(NoticeState.WITHDRAWN, row(e)!!.state)
        Thread.sleep(1_500)
        assertTrue(shown(e) == null)
        projects.setStatus(project.id, ProjectStore.Status.CLOSED)
    }
}
