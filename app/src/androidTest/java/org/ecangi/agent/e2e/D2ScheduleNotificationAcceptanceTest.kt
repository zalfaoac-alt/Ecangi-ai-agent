package org.ecangi.agent.e2e

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.ecangi.agent.iaaa.schedule.ScheduledWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.ZoneId

/** Isolated-emulator fixture: actual receiver and NotificationManager, without waiting on the OS alarm clock. */
@RunWith(AndroidJUnit4::class)
class D2ScheduleNotificationAcceptanceTest {
    @get:Rule val notifications = GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS)

    @Test fun receiverPostsRealNotificationAndPersistsCompletionButNotForCancelledEntry() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext.applicationContext
        val manager = context.getSystemService(NotificationManager::class.java)
        val store = ScheduledWorker.store(context)
        val whenDue = LocalDateTime.now().minusMinutes(1).withSecond(0).withNano(0).toString()
        val cancelled = store.add(false, whenDue, "D2 cancelled fixture")
        val enabled = store.add(false, whenDue, "D2 delivered fixture")
        val disabled = requireNotNull(store.update(cancelled.id) { it.copy(enabled = false) })
        val enabledNotification = enabled.id.hashCode() and Int.MAX_VALUE
        val cancelledNotification = cancelled.id.hashCode() and Int.MAX_VALUE
        try {
            assertTrue(ScheduledWorker.notificationsAllowed(context))
            assertTrue(enabledNotification != cancelledNotification)
            val receiver = ScheduledWorker.Alarm()
            instrumentation.runOnMainSync {
                receiver.onReceive(context, alarm(context, cancelled.id))
                receiver.onReceive(context, alarm(context, enabled.id))
            }
            val end = SystemClock.elapsedRealtime() + 8000
            var delivered = manager.activeNotifications.singleOrNull { it.id == enabledNotification }
            while (delivered == null && SystemClock.elapsedRealtime() < end) {
                SystemClock.sleep(50)
                delivered = manager.activeNotifications.singleOrNull { it.id == enabledNotification }
            }
            assertNotNull("Android NotificationManager did not expose the posted notification", delivered)
            assertEquals(enabled.text, delivered?.notification?.extras?.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertFalse(manager.activeNotifications.any { it.id == cancelledNotification })
            val observed = requireNotNull(ScheduledWorker.store(context).get(enabled.id, requireCurrent = true))
            assertFalse(observed.enabled)
            assertFalse(observed.missed)
            assertTrue(observed.lastRun.isNotBlank())
            assertEquals(disabled, ScheduledWorker.store(context).get(cancelled.id, requireCurrent = true))
        } finally {
            manager.cancel(enabledNotification)
            manager.cancel(cancelledNotification)
            store.update(enabled.id) { it.copy(enabled = false) }
        }
    }

    @Test fun systemAlarmPostsAtOrAfterTheRequestedMinuteAndSkipsCancelledAlarm() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val manager = context.getSystemService(NotificationManager::class.java)
        val alarms = context.getSystemService(AlarmManager::class.java)
        val store = ScheduledWorker.store(context)
        val time = LocalDateTime.now().plusSeconds(15).withSecond(0).withNano(0).plusMinutes(1)
        val dueMillis = time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val enabled = store.add(false, time.toString(), "D2 platform alarm fixture")
        val cancelled = store.add(false, time.toString(), "D2 cancelled platform alarm fixture")
        val enabledNotification = enabled.id.hashCode() and Int.MAX_VALUE
        val cancelledNotification = cancelled.id.hashCode() and Int.MAX_VALUE
        try {
            assertTrue(ScheduledWorker.notificationsAllowed(context))
            assertTrue(enabledNotification != cancelledNotification)
            val exact = alarms.canScheduleExactAlarms()
            assertTrue("Fixture must register before the due minute", System.currentTimeMillis() < dueMillis)
            ScheduledWorker.plan(context, enabled)
            ScheduledWorker.plan(context, cancelled)
            val disabled = requireNotNull(store.update(cancelled.id) { it.copy(enabled = false) })
            ScheduledWorker.plan(context, disabled)

            Log.i("D2ScheduleClock", "registered exact=$exact due=$dueMillis now=${System.currentTimeMillis()}")
            val maxDelayMillis = 100_000L // bounded lab check, not the Android delivery guarantee
            val deadline = SystemClock.elapsedRealtime() +
                (dueMillis - System.currentTimeMillis()).coerceAtLeast(0L) + maxDelayMillis
            var delivered = manager.activeNotifications.singleOrNull { it.id == enabledNotification }
            while (delivered == null && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(100)
                delivered = manager.activeNotifications.singleOrNull { it.id == enabledNotification }
            }
            val observed = requireNotNull(delivered) {
                "Android did not post within the bounded alarm test; exact=$exact due=$dueMillis"
            }
            Log.i("D2ScheduleClock", "posted=${observed.postTime} delayMs=${observed.postTime - dueMillis} exact=$exact")
            assertTrue("Alarm posted before the requested minute", observed.postTime >= dueMillis)
            assertEquals(enabled.text, observed.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertFalse(manager.activeNotifications.any { it.id == cancelledNotification })
            assertEquals(disabled, ScheduledWorker.store(context).get(cancelled.id, requireCurrent = true))
            var persisted = requireNotNull(ScheduledWorker.store(context).get(enabled.id, requireCurrent = true))
            while (persisted.enabled && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(50)
                persisted = requireNotNull(ScheduledWorker.store(context).get(enabled.id, requireCurrent = true))
            }
            assertFalse("After posting, the one-time reminder must be marked complete on disk", persisted.enabled)
            assertFalse(persisted.missed)
            assertTrue(persisted.lastRun.isNotBlank())
        } finally {
            listOf(enabled.id, cancelled.id).forEach { id ->
                store.update(id) { it.copy(enabled = false) }?.let { ScheduledWorker.plan(context, it) }
            }
            manager.cancel(enabledNotification)
            manager.cancel(cancelledNotification)
        }
    }

    private fun alarm(context: Context, id: String) =
        Intent(context, ScheduledWorker.Alarm::class.java).putExtra("schedule_id", id)
}
