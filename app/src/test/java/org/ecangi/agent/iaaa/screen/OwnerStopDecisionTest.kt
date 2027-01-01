package org.ecangi.agent.iaaa.screen

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnerStopDecisionTest {
    private fun marker() = File(Files.createTempDirectory("stop-decision").toFile(), "guard")
    @Test fun failedPreferencesWriteCannotLoseStopOnRestart() {
        val file = marker()
        assertTrue(OwnerStopDecision(file, { false }, { false }).stop())
        assertTrue(OwnerStopDecision(file, { false }, { false }).stopped())
    }

    @Test fun successfulPreferenceWriteWorksEvenIfMarkerCannotBeWritten() {
        val file = marker().apply { parentFile.delete() }
        var saved = false
        val store = OwnerStopDecision(file, { saved }, { saved = it; true })
        assertTrue(store.stop())
        assertTrue(OwnerStopDecision(file, { saved }, { true }).stopped())
    }

    @Test fun bothWritesFailAndStopIsNotReportedDurable() {
        val file = marker().apply { parentFile.delete() }
        assertFalse(OwnerStopDecision(file, { false }, { false }).stop())
    }

    @Test fun resumeRequiresSuccessfulPreferenceWriteThenRemovalOfMarker() {
        val file = marker()
        var saved = false
        var fail = false
        fun store() = OwnerStopDecision(file, { saved }, {
            if (fail) false else { saved = it; true }
        })
        assertTrue(store().stop())
        fail = true
        assertFalse(store().resume())
        assertTrue(store().stopped())
        fail = false
        assertTrue(store().resume())
        assertFalse(store().stopped())
    }

    @Test fun resumeCannotEnableWhenDurableStopMarkerCannotBeRemoved() {
        val file = marker().apply { mkdir(); File(this, "blocked").writeText("guard") }
        val store = OwnerStopDecision(file, { false }, { true })
        assertFalse(store.resume())
        assertTrue(store.stopped())
    }

    @Test fun corruptPreferenceReadFailsClosed() {
        assertTrue(OwnerStopDecision(marker(), { error("invalid storage") }, { false }).stopped())
    }
}
