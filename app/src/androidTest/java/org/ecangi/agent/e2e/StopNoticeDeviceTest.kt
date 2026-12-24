package org.ecangi.agent.e2e

import android.view.View
import android.widget.TextView
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.components.ServiceStoppedBar
import org.ecangi.agent.iaaa.learning.LearningModule
import org.ecangi.agent.iaaa.learning.LearningPermit
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.EagleOverlay
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.screen.StopNoticeLine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/**
 * AL-01-R1 on Android: what the owner reads after his real Stop, in the chat and over other apps, for as long as one
 * allowed save hangs and after it has ended.
 */
@RunWith(AndroidJUnit4::class)
class StopNoticeDeviceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext
    private val finishing by lazy { app.getString(R.string.drawer_stop_finishing) }
    private val leave = CountDownLatch(1)
    private lateinit var hung: Thread

    @Before fun start() {
        ScreenPolicy.resume(byOwner = true)
        assertTrue(ModuleRegistry.forApp(app).setEnabled(LearningModule.ID, true))
        val gate = LearningPermit.gate(listOf(checkNotNull(LearningPermit.of(ModuleRegistry.forApp(app)))))
        val inside = CountDownLatch(1)
        hung = thread { gate.commit { inside.countDown(); leave.await() } }
        inside.await()
    }

    @After fun end() { finish(); ScreenPolicy.resume(byOwner = true) }
    private fun finish() { leave.countDown(); hung.join() }
    private fun ui(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Test fun theChatSaysItIsNotFinishedUntilItIsAndNoLonger() {
        compose.setContent { MaterialTheme { ServiceStoppedBar() } }
        compose.onNodeWithTag(TAG).assertDoesNotExist()
        ui { ScreenPolicy.stopAll(byOwner = true) }
        compose.onNodeWithTag(TAG).assertIsDisplayed()
        finish()
        compose.waitUntil(WAIT_MS) { compose.onAllNodesWithTag(TAG).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("eagle-enable-service").assertIsDisplayed()
    }

    @Test fun overOtherAppsTheNoticeOutlivesItsUsualTimeAndEndsWithTheSave() {
        lateinit var view: TextView
        lateinit var line: StopNoticeLine
        val listener: (Boolean) -> Unit = { instrumentation.targetContext.mainExecutor.execute { line.say() } }
        ui { view = TextView(app); line = StopNoticeLine(view).also { it.start() } }
        ScreenPolicy.addStopListener(listener)
        try {
            assertEquals(View.GONE, view.visibility)
            ui { ScreenPolicy.stopAll(byOwner = true) }
            shows(view, finishing)
            Thread.sleep(StopNoticeLine.NOTICE_MILLIS + 1_500)
            shows(view, finishing)
            finish()
            shows(view, EagleOverlay.STOPPED_LABEL)
            ScreenPolicy.resume(byOwner = true)
            until { view.visibility == View.GONE }
        } finally { ScreenPolicy.removeStopListener(listener); ui { line.end() } }
    }

    /** He resumes while it hangs: nothing is said about Stop. He stops again: it is said again. */
    @Test fun resumingHidesItAndStoppingAgainSaysItAgain() {
        lateinit var view: TextView
        lateinit var line: StopNoticeLine
        val listener: (Boolean) -> Unit = { instrumentation.targetContext.mainExecutor.execute { line.say() } }
        ui { view = TextView(app); line = StopNoticeLine(view).also { it.start() } }
        ScreenPolicy.addStopListener(listener)
        try {
            repeat(2) {
                ui { ScreenPolicy.stopAll(byOwner = true) }
                shows(view, finishing)
                ScreenPolicy.resume(byOwner = true)
                until { view.visibility == View.GONE }
            }
            ui { ScreenPolicy.stopAll(byOwner = true) }
            finish()
            shows(view, EagleOverlay.STOPPED_LABEL)
        } finally { ScreenPolicy.removeStopListener(listener); ui { line.end() } }
    }

    private fun shows(view: TextView, text: String) = until { view.visibility == View.VISIBLE && view.text.toString() == text }

    private fun until(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + WAIT_MS
        var met = false
        while (!met && System.currentTimeMillis() < end) { ui { met = condition() }; if (!met) Thread.sleep(20) }
        assertTrue(met)
    }

    private companion object {
        const val TAG = "eagle-stop-finishing"
        const val WAIT_MS = 5_000L
    }
}
