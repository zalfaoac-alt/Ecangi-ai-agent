package org.ecangi.agent.e2e

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.QuietHours
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.predictive.PredictiveModule
import org.ecangi.agent.iaaa.predictive.PredictiveNotification
import org.ecangi.agent.iaaa.predictive.PredictiveRuntime
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneOffset
import java.util.TimeZone

@RunWith(AndroidJUnit4::class)
class PredictiveNotificationAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    @Test fun notificationTapOpensReviewAndFallsBackWhenDisabledOrStopped() {
        val app = compose.activity.applicationContext
        val registry = ModuleRegistry.forApp(app)
        val runtime = PredictiveRuntime.get(app)
        val manager = requireNotNull(app.getSystemService(NotificationManager::class.java))
        val tag = "predictive-screen"
        fun actualNotificationIntent(): PendingIntent {
            assertTrue(PredictiveNotification.allowed(app))
            PredictiveNotification.post(app)
            compose.waitUntil(10_000) { manager.activeNotifications.any { it.notification.channelId == "eagle-predictive" } }
            val notification = manager.activeNotifications.single { it.notification.channelId == "eagle-predictive" }.notification
            assertEquals(Notification.VISIBILITY_SECRET, notification.visibility)
            assertEquals(PredictiveNotification.copy(app.resources.configuration.locales[0].language).second,
                notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            return requireNotNull(notification.contentIntent)
        }
        fun tapActualNotification(intent: PendingIntent) {
            intent.send()
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            compose.waitForIdle()
        }
        ScreenPolicy.resume(byOwner = true)
        assertTrue(registry.setEnabled(PredictiveModule.ID, true, confirmed = true))
        assertTrue(runtime.configure(registry, false, false, false))
        try {
            val issued = actualNotificationIntent()
            tapActualNotification(issued)
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag(tag).assertIsDisplayed()
            compose.onNodeWithText(compose.activity.getString(R.string.predictive_close)).performClick()
            assertTrue(registry.setEnabled(PredictiveModule.ID, false))
            // A stale already-issued PendingIntent after disabling must not restore the module.
            tapActualNotification(issued)
            compose.onNodeWithTag("eagle-menu").assertIsDisplayed()
            compose.onNodeWithTag(tag).assertDoesNotExist()
            assertFalse(registry.isEnabled(PredictiveModule.ID))
            assertTrue(registry.setEnabled(PredictiveModule.ID, true, confirmed = true))
            val beforeStop = actualNotificationIntent()
            ScreenPolicy.stopAll(byOwner = true)
            tapActualNotification(beforeStop)
            compose.onNodeWithTag("eagle-menu").assertIsDisplayed()
            compose.onNodeWithTag(tag).assertDoesNotExist()
            assertTrue(ScreenPolicy.stopped.get())
            assertTrue(runtime.consent.value.token.isEmpty())
        } finally {
            PredictiveNotification.cancel(app)
            ScreenPolicy.resume(byOwner = true)
            registry.setEnabled(PredictiveModule.ID, false)
        }
    }

    /** The owner's quiet hours and chosen language cover this alert like Eagle's other own notices. */
    @Test fun quietHoursDeliverTheAlertSilentlyInTheChosenLanguage() {
        val app = compose.activity.applicationContext
        val manager = requireNotNull(app.getSystemService(NotificationManager::class.java))
        val zone = TimeZone.getDefault()
        val preset = QuietHours.preset(app)
        fun postedAt(hour: Int, preset: Int): Notification {
            val now = Instant.now().atOffset(ZoneOffset.UTC).hour
            TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.ofHours((hour - now + 36) % 24 - 12)))
            QuietHours.set(app, preset)
            PredictiveNotification.cancel(app)
            compose.waitUntil(10_000) { predictive(manager).isEmpty() }
            assertTrue(PredictiveNotification.allowed(app))
            PredictiveNotification.post(app)
            compose.waitUntil(10_000) { predictive(manager).isNotEmpty() }
            return predictive(manager).single()
        }
        try {
            val quiet = postedAt(hour = 2, preset = 1)
            assertEquals("eagle-predictive_quiet", quiet.channelId)
            assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(quiet.channelId).importance)
            assertEquals(PredictiveNotification.copy(AppLanguage.current(app)).second,
                quiet.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertEquals(Notification.VISIBILITY_SECRET, quiet.visibility)
            assertEquals("eagle-predictive", postedAt(hour = 12, preset = 1).channelId)
            assertEquals("eagle-predictive", postedAt(hour = 2, preset = 0).channelId)
        } finally {
            TimeZone.setDefault(zone)
            QuietHours.set(app, preset)
            PredictiveNotification.cancel(app)
        }
    }

    private fun predictive(manager: NotificationManager) =
        manager.activeNotifications.map { it.notification }.filter { it.channelId.startsWith("eagle-predictive") }
}
