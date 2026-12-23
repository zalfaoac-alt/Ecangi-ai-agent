package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.KeyWrap
import org.ecangi.agent.iaaa.deepmemory.MemoryWriteHealth
import org.ecangi.agent.iaaa.deepmemory.MemoryWriteHealth.Kind.LEARNING
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import kotlin.concurrent.thread

/** AL-MEM-02: a failed save used to disappear without a trace. */
class ExperienceKeeperTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyWrap.newKey()
    private val day = LocalDate.of(2026, 12, 23)
    private val counts by lazy { ExperienceStore(File(tmp.root, "counts/${ExperienceStore.FILE_NAME}")) }
    private val inbox by lazy { ExperienceInbox(File(tmp.root, ExperienceInbox.FILE_NAME)) }
    private fun seen() = Observation(day, DayPart.NIGHT, mapOf("dial" to Outcome.WORKED))
    private fun total() = counts.load().days[day]?.tools?.get("dial")?.worked ?: 0

    @Before fun sealed() { DeviceKey.override = { key }; MemoryWriteHealth.saved(LEARNING) }
    @After fun reset() { DeviceKey.override = null; MemoryWriteHealth.saved(LEARNING) }

    @Test fun aRefusedWriteIsKeptShownAndCountedOnceLater() {
        val blocker = File(tmp.root, "counts").apply { writeText("a file where the folder should be") }
        val keeper = ExperienceKeeper()
        keeper.count(counts, inbox, seen())
        keeper.count(counts, inbox, seen())
        assertEquals(2, inbox.load().size)
        assertTrue(LEARNING in MemoryWriteHealth.problems())
        assertTrue(blocker.delete())
        ExperienceKeeper().count(counts, inbox, seen())   // after a restart of the app
        assertEquals(3, total())
        assertTrue(inbox.load().isEmpty())
        assertFalse(LEARNING in MemoryWriteHealth.problems())
    }

    @Test fun evenWithoutAnyStorageItStaysInThisProcessAndIsShown() {
        val keeper = ExperienceKeeper()
        DeviceKey.override = { null }
        DeviceKey.init(tmp.root)
        try {
            keeper.count(counts, inbox, seen())
            assertTrue(LEARNING in MemoryWriteHealth.problems())
        } finally { DeviceKey.resetForTests() }
        DeviceKey.override = { key }
        keeper.count(counts, inbox, seen())
        assertEquals(2, total())
    }

    @Test fun duringARestoreItWaitsInTheInbox() {
        ExperienceKeeper().defer(inbox, seen())
        assertEquals(0, total())
        ExperienceKeeper().count(counts, inbox, seen())
        assertEquals(2, total())
    }

    @Test fun answersThatEndTogetherAreAllCounted() {
        val keeper = ExperienceKeeper()
        List(8) { thread { repeat(10) { keeper.count(counts, inbox, seen()) } } }.forEach { it.join() }
        assertEquals(80, total())
    }
}
