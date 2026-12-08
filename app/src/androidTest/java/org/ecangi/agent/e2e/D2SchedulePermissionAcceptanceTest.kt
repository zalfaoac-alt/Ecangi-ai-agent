package org.ecangi.agent.e2e

import android.Manifest
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.schedule.ScheduledWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime

@RunWith(AndroidJUnit4::class)
class D2SchedulePermissionAcceptanceTest {
    @Test fun platformAlarmWithDeniedNotificationPermissionPersistsMissedUntilAcknowledged() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val manager = app.getSystemService(NotificationManager::class.java)
        val store = ScheduledWorker.store(app)
        assertEquals(PackageManager.PERMISSION_DENIED, app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS))
        assertFalse(ScheduledWorker.notificationsAllowed(app))

        // An overdue one-time reminder exercises the same production alarm-registration call as reboot replanning.
        val due = LocalDateTime.now().minusMinutes(1).withSecond(0).withNano(0)
        val pending = store.add(false, due.toString(), "D2 denied permission fixture")
        val id = pending.id.hashCode() and Int.MAX_VALUE
        try {
            ScheduledWorker.plan(app, pending)
            val deadline = SystemClock.elapsedRealtime() + 60_000L
            var state = requireNotNull(store.get(pending.id, requireCurrent = true))
            while (state.enabled && SystemClock.elapsedRealtime() < deadline) {
                assertFalse(manager.activeNotifications.any { it.id == id })
                SystemClock.sleep(100)
                state = requireNotNull(store.get(pending.id, requireCurrent = true))
            }
            assertFalse("The platform alarm must reach the app despite denied notification permission", state.enabled)
            assertTrue(state.missed)
            assertTrue(state.lastRun.isNotBlank())
            assertFalse(manager.activeNotifications.any { it.id == id })
            repeat(2) {
                assertEquals(state, ScheduledWorker.missed(app).single { it.id == pending.id })
            }
            ScheduledWorker.acknowledge(app, listOf(pending.id))
            assertFalse(requireNotNull(ScheduledWorker.store(app).get(pending.id, requireCurrent = true)).missed)
            assertFalse(ScheduledWorker.missed(app).any { it.id == pending.id })
        } finally {
            store.update(pending.id) { it.copy(enabled = false) }?.let { ScheduledWorker.plan(app, it) }
            manager.cancel(id)
        }
    }
}
