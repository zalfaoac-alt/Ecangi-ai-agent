package org.ecangi.agent.iaaa.council

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CouncilBrakeTest {
    @get:Rule val folder = TemporaryFolder()
    private val hour = 3_600_000L

    private fun brake(file: File?) = CouncilBrake(file, 3, hour)
    private fun record(vararg times: Long) = folder.newFile().apply { writeText(times.joinToString("\n")) }
    private fun full(b: CouncilBrake) = b.check() == CouncilBrake.TOO_MANY

    @Test fun withoutARecordItStartsFreshAndCountsUp() {
        val b = brake(File(folder.root, "brake.txt"))
        repeat(3) { assertNull(b.check()) }
        assertEquals(CouncilBrake.TOO_MANY, b.check())
    }

    @Test fun anEmptyRecordIsNotZeroUsage() {
        assertTrue(full(brake(record())))
    }

    @Test fun aBlankOrNonNumericRecordIsNotZeroUsage() {
        val blank = folder.newFile().apply { writeText("  \n\t\n") }
        val junk = folder.newFile().apply { writeText("12\nabc\n") }
        assertTrue(full(brake(blank)))
        assertTrue(full(brake(junk)))
    }

    @Test fun anUnreadableRecordIsNotZeroUsage() {
        assertTrue(full(brake(folder.newFolder("is-a-directory"))))
    }

    @Test fun usageIsNotDiscardedBecauseTheClockMovedBackwards() {
        val ahead = System.currentTimeMillis() + 10 * hour
        assertTrue(full(brake(record(ahead, ahead, ahead))))
    }

    @Test fun oldUsageExpiresAfterTheWindow() {
        val old = System.currentTimeMillis() - 2 * hour
        assertNull(brake(record(old, old, old)).check())
    }

    @Test fun theRecordIsReplacedAtomicallyAndKeepsEveryCount() {
        val file = File(folder.root, "brake.txt")
        val b = brake(file)
        b.check(); b.check()
        assertEquals(2, file.readLines().size)
        assertFalse("no half-written temp file is left", File(folder.root, "brake.txt.tmp").exists())
        assertTrue(brake(file).check() == null && full(brake(file)))
    }

    @Test fun anInterruptedWriteLeavesThePreviousValidRecord() {
        val now = System.currentTimeMillis()
        val file = record(now, now, now)
        File(file.parentFile, file.name + ".tmp").writeText("12")
        assertTrue("the leftover partial temp file does not matter", full(brake(file)))
        assertEquals(3, file.readLines().size)
    }

    @Test fun aRecordThatCannotBeSavedRefusesAndCountsNothing() {
        val b = brake(File(File(folder.root, "missing"), "brake.txt"))
        assertEquals(CouncilBrake.UNAVAILABLE, b.check())
        File(folder.root, "missing").mkdirs()
        repeat(3) { assertNull("nothing was counted by the refusal", b.check()) }
    }
}
