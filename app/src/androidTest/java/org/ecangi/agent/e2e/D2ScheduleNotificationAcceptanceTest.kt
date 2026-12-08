package org.ecangi.agent.e2e

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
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

    private fun alarm(context: Context, id: String) =
        Intent(context, ScheduledWorker.Alarm::class.java).putExtra("schedule_id", id)
}
