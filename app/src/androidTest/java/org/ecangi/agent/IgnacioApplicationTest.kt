package org.ecangi.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.ScratchCopies
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The Android process must restore its Stop decision before any activity is opened. */
@RunWith(AndroidJUnit4::class)
class IgnacioApplicationTest {
    @Test fun applicationStartupRestoresPersistedStopBeforeActivityCreation() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        assertTrue(app is IgnacioApplication)
        val saved = app.getSharedPreferences("eagle_stop", 0).getBoolean("stopped", false)
        assertEquals(saved, ScreenPolicy.stopped.get())
    }

    /** What a killed Eagle left of his files is in the private folder that the start empties, and nothing else is. */
    @Test fun scratchCopiesLieInThePrivateFolderThatTheStartEmpties() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val other = File(app.cacheDir, "not-a-copy.pdf").apply { writeText("stays") }
        try {
            val copy = ScratchCopies.create("eagle", ".pdf").apply { writeText("a copy") }
            assertEquals(ScratchCopies.folder(app.cacheDir).canonicalFile, copy.parentFile?.canonicalFile)
            ScratchCopies.clear(app.cacheDir)
            assertFalse(copy.exists())
            assertTrue(other.exists())
        } finally {
            other.delete()
        }
    }
}
