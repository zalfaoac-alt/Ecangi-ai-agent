package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.BackgroundTaskController
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The Stop listener as the app itself registers it at process start; every check reads the list from disk. */
@RunWith(AndroidJUnit4::class)
class BackgroundTaskStopDeviceTest : InstrumentationBase() {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    @Before @After fun running() = ScreenPolicy.resume(byOwner = true)

    @Test fun stopThenImmediateReEnableNeverRevivesABackgroundTask() {
        val task = BackgroundTaskStore(app.filesDir).create(listOf("waiting step"))
        ScreenPolicy.stopAll(byOwner = true)
        ScreenPolicy.resume(byOwner = true)
        BackgroundTaskController(app).recoverAbandoned()
        assertEquals(BackgroundTaskStore.State.CANCELLED, BackgroundTaskStore(app.filesDir).get(task.id)?.state)
    }
}
