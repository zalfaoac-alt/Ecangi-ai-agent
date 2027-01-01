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

    /** The original guarantee of settling before a backup, seen from its result: counted once, nothing revoked. */
    @Test fun settlingBeforeABackupCountsWhatWasStoredAndNothingRevoked() {
        var holds = true
        val keeper = ExperienceKeeper()
        keeper.defer(inbox, seen(), permit)
        DeviceKey.override = { null }
        DeviceKey.init(tmp.root)
        try { keeper.count(counts, inbox, seen(), LearningPermit { holds }) } finally { DeviceKey.resetForTests() }
        DeviceKey.override = { key }
        holds = false
        repeat(2) { assertTrue(keeper.whenSecured(inbox) {}) }
        val carried = counts.load().with(inbox.load())
        assertEquals("what the copy carries", 1, carried.days.getValue(day).tools.getValue("dial").worked)
        assertEquals("counted once more changes nothing", carried, carried.with(inbox.load()))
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

    /** AL-01-R2: from its arrival on, and before any storage was tried, no copy is complete without it. */
    @Test fun nothingIsReportedWhileOneIsInNoStorage() {
        val keeper = ExperienceKeeper()
        var reports = 0
        val report = { reports++; Unit }
        assertTrue(keeper.whenSecured(inbox, report))
        DeviceKey.override = { null }
        DeviceKey.init(tmp.root)
        try {
            keeper.arrived(seen(), permit)
            assertFalse(keeper.whenSecured(inbox, report))
            assertEquals(1, reports)
        } finally { DeviceKey.resetForTests() }
        DeviceKey.override = { key }
        assertTrue(keeper.whenSecured(inbox, report))
        assertEquals("stored first, then reported", 2 to 1, reports to inbox.load().size)
    }

    /** One that ends while success is being recorded arrives after it, never unnoticed in between. */
    @Test fun oneThatArrivesDuringTheReportIsTheNextCopysAndIsNotLost() {
        val keeper = ExperienceKeeper()
        val late = thread(start = false) { keeper.count(counts, inbox, seen(), permit) }
        assertTrue(keeper.whenSecured(inbox) {
            late.start()
            while (late.state != Thread.State.BLOCKED) Thread.yield()
            assertEquals(0, total())
        })
        late.join()
        assertEquals(1, total())
    }

    /** One of several waiting is revoked at the last moment: the write is refused, the authorized ones are kept. */
    @Test fun whenTheWriteIsRefusedForOneTheOthersAreStillStored() {
        val keeper = ExperienceKeeper()
        var asked = 0
        keeper.arrived(seen(), LearningPermit { ++asked == 1 })   // true when looked at first, false at the last step
        keeper.count(counts, inbox, seen(), permit)
        assertEquals(0, total())
        assertEquals("the authorized one waits in storage", 1, inbox.load().size)
        assertTrue(keeper.whenSecured(inbox) {})
        keeper.count(counts, inbox, seen(), permit)
        assertEquals(2, total())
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
