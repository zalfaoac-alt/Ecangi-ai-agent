package org.ecangi.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** The Android process must restore its Stop decision before any activity is opened. */
@RunWith(AndroidJUnit4::class)
class IgnacioApplicationTest {
    @Test fun applicationStartupRestoresPersistedStopBeforeActivityCreation() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        assertTrue(app is IgnacioApplication)
        val saved = app.getSharedPreferences("eagle_stop", 0).getBoolean("stopped", false)
        assertEquals(saved, ScreenPolicy.stopped.get())
    }
}
