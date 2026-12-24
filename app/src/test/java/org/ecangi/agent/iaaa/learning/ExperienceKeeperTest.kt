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
    private val permit = LearningPermit { true }
    private fun total() = counts.load().days[day]?.tools?.get("dial")?.worked ?: 0

    @Before fun sealed() { DeviceKey.override = { key }; MemoryWriteHealth.saved(LEARNING) }
    @After fun reset() { DeviceKey.override = null; MemoryWriteHealth.saved(LEARNING) }

    @Test fun aRefusedWriteIsKeptShownAndCountedOnceLater() {
        val blocker = File(tmp.root, "counts").apply { writeText("a file where the folder should be") }
        val keeper = ExperienceKeeper()
        keeper.count(counts, inbox, seen(), permit)
        keeper.count(counts, inbox, seen(), permit)
        assertEquals(2, inbox.load().size)
        assertTrue(LEARNING in MemoryWriteHealth.problems())
        assertTrue(blocker.delete())
        ExperienceKeeper().count(counts, inbox, seen(), permit)   // after a restart of the app
        assertEquals(3, total())
        assertTrue(inbox.load().isEmpty())
        assertFalse(LEARNING in MemoryWriteHealth.problems())
    }

    @Test fun evenWithoutAnyStorageItStaysInThisProcessAndIsShown() {
        val keeper = ExperienceKeeper()
        DeviceKey.override = { null }
        DeviceKey.init(tmp.root)
        try {
            keeper.count(counts, inbox, seen(), permit)
            assertTrue(LEARNING in MemoryWriteHealth.problems())
        } finally { DeviceKey.resetForTests() }
        DeviceKey.override = { key }
        keeper.count(counts, inbox, seen(), permit)
        assertEquals(2, total())
    }

    @Test fun duringARestoreItWaitsInTheInbox() {
        ExperienceKeeper().defer(inbox, seen(), permit)
        assertEquals(0, total())
        ExperienceKeeper().count(counts, inbox, seen(), permit)
        assertEquals(2, total())
    }

    @Test fun answersThatEndTogetherAreAllCounted() {
        val keeper = ExperienceKeeper()
        List(8) { thread { repeat(10) { keeper.count(counts, inbox, seen(), permit) } } }.forEach { it.join() }
        assertEquals(80, total())
    }

    /** AL-01: an observation that never reached storage must not be written after its permit ended. */
    @Test fun whatWasNeverStoredEndsWithItsPermitAndTheRestIsCounted() {
        var first = true
        val keeper = ExperienceKeeper()
        DeviceKey.override = { null }
        DeviceKey.init(tmp.root)
        try {
            keeper.count(counts, inbox, seen(), LearningPermit { first })
            keeper.count(counts, inbox, seen(), permit)
        } finally { DeviceKey.resetForTests() }
        DeviceKey.override = { key }
        first = false
        keeper.count(counts, inbox, seen(), permit)
        assertEquals(2, total())
        assertTrue(inbox.load().isEmpty())
    }

    @Test fun forgettingTheCountsAlsoForgetsWhatWaitsAndKeepsHisDecisions() {
        val keeper = ExperienceKeeper()
        keeper.count(counts, inbox, seen(), permit)
        counts.rule("weak:a", OwnerRuling(Ruling.REJECTED, day))
        keeper.defer(inbox, seen(), permit)
        keeper.forget(counts, inbox)
        assertTrue(inbox.load().isEmpty())
        assertEquals(1, counts.load().rulings.size)
        keeper.count(counts, inbox, seen(), permit)
        assertEquals("only the new one", 1, total())
    }

    /** Before a copy: what only this process holds is stored first, and never one whose permit ended unwritten. */
    @Test fun securingBeforeABackupStoresWhatIsAuthorizedAndNothingRevoked() {
        var holds = true
        val keeper = ExperienceKeeper()
        keeper.defer(inbox, seen(), permit)
        DeviceKey.override = { null }
        DeviceKey.init(tmp.root)
        try {
            keeper.count(counts, inbox, seen(), LearningPermit { holds })
            assertFalse("still in no storage, so no copy is complete", keeper.secure(inbox))
        } finally { DeviceKey.resetForTests() }
        DeviceKey.override = { key }
        holds = false
        repeat(2) { assertTrue(keeper.secure(inbox)) }
        assertEquals(1, inbox.load().size)
        keeper.count(counts, inbox, seen(), permit)
        assertEquals(2, total())
        assertTrue(inbox.load().isEmpty())
    }
}
