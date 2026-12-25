package org.ecangi.agent.iaaa.promises

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** CM-03 of Dot's audit: a file that could not be read once is not finished. */
class FileProgressTest {
    private val hour = 3_600_000L
    private val now = CommitmentFixtures.NOW
    private val file = CommitmentFiles.Entry("content://a", "a", "a.txt", false, 5, 9)
    private fun FileProgress.saved() = FileProgress.of(text, file)

    @Test fun aFailureKeepsWhatWasReadAndWaitsLongerEachTime() {
        var progress = FileProgress.of(null, file).read(6).saved()
        assertEquals(6, progress.reached)
        var at = now
        val waits = (1 until FileProgress.MOST).map {
            progress = progress.failed(at).saved()
            assertEquals(6, progress.reached)
            assertFalse(progress.finished)
            val wait = generateSequence(1L) { it + 1 }.first { hours -> progress.due(at + hours * hour) }
            at += wait * hour
            wait
        }
        assertEquals(listOf(1L, 2L, 4L, 8L, 16L), waits)
        assertTrue("given up, not for ever tried", progress.failed(at).saved().finished)
    }

    @Test fun aSuccessForgetsFailuresAndANewVersionStartsAfresh() {
        val back = FileProgress.of(null, file).failed(now).read(null).saved()
        assertTrue(back.finished)
        assertFalse(FileProgress.of(back.text, file.copy(modified = 6)).finished)
        assertTrue("a clock set back does not hold it up", FileProgress.of(null, file).failed(now).due(now - hour))
    }

    @Test fun whatAnEarlierVersionOfEagleSavedIsUnderstood() {
        assertTrue(FileProgress.of("5:9", file).finished)
        assertEquals(6, FileProgress.of("5:9@6", file).reached)
    }
}
