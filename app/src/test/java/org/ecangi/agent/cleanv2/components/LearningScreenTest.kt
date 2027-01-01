package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The behaviour of the screen runs on Android in LearningAcceptanceTest; these are the rules its source must keep. */
class LearningScreenTest {
    private val source = File("src/main/java/org/ecangi/agent/cleanv2/components/LearningScreen.kt").readText()

    @Test fun everyChangeWaitsForARestoreInProgress() {
        assertTrue(source.contains("MemoryBackup.changeMemory(context, null) {"))
        assertTrue(source.substringBefore("private suspend fun change").contains("change(context, block)"))
    }

    @Test fun clearingGoesThroughTheOneOwnerOfWhatWaits() {
        assertTrue(source.contains("act { _, _ -> ExperienceObserver.forget(context); true }"))
        assertFalse(source.contains("clearCounts"))
    }

    @Test fun lookingAtTheScreenNeverApprovesAnything() {
        assertTrue(source.contains("LaunchedEffect(Unit) { act { _, _ -> true } }"))
        assertFalse(source.substringBefore("private fun learningBody").contains(".approve("))
    }
}
