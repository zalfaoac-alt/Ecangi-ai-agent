package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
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

class ExperienceStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val day = LocalDate.of(2026, 12, 22)
    private val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun file() = File(tmp.root, ExperienceStore.FILE_NAME)
    private fun store() = ExperienceStore(file())

    @Before fun sealed() { DeviceKey.override = { key } }
    @After fun reset() { DeviceKey.override = null }

    @Test fun countsAndRulingsSurviveARestartAndAreSealedOnDisk() {
        store().record(day, DayPart.EVENING, mapOf("web_search" to Outcome.WORKED))
        store().record(day, DayPart.EVENING, mapOf("web_search" to Outcome.FAILED, "dial" to Outcome.DECLINED))
        store().rule("weak:x", OwnerRuling(Ruling.REJECTED, day))
        val s = store().load()
        assertEquals(Tally(1, 1), s.days.getValue(day).tools["web_search"])
        assertEquals(2, s.days.getValue(day).parts[DayPart.EVENING])
        assertEquals(Ruling.REJECTED, s.rulings.getValue("weak:x").ruling)
        assertTrue(MemoryCrypto.isSealed(file().readBytes()))
        assertFalse(String(file().readBytes(), Charsets.ISO_8859_1).contains("web_search"))
    }

    @Test fun aNameThatIsNotAToolNameIsNeverStored() {
        store().record(day, DayPart.NIGHT, mapOf("call Sami at 03/123456" to Outcome.WORKED,
            "ok_tool" to Outcome.WORKED))
        assertEquals(setOf("ok_tool"), store().load().days.getValue(day).tools.keys)
    }

    /** Owner's rule (audit AL-MEM-04): nothing he authorized Eagle to remember is dropped, however old. */
    @Test fun noDayIsEverDropped() {
        val old = day.minusYears(3)
        store().record(old, DayPart.NIGHT, mapOf("dial" to Outcome.DECLINED))
        store().rule("declined:dial", OwnerRuling(Ruling.REJECTED, old))
        store().record(day, DayPart.NIGHT, emptyMap())
        assertEquals(setOf(old, day), store().load().days.keys)
        assertEquals(Tally(declined = 1), store().load().days.getValue(old).tools["dial"])
        assertEquals(1, store().load().rulings.size)
    }

    @Test fun anObservationOfferedAgainIsCountedOnce() {
        val o = Observation(day, DayPart.NIGHT, mapOf("dial" to Outcome.WORKED))
        store().absorb(listOf(o))
        store().absorb(listOf(o, Observation(day, DayPart.NIGHT, mapOf("dial" to Outcome.WORKED))))
        assertEquals(Tally(worked = 2), store().load().days.getValue(day).tools["dial"])
    }

    /** An inbox write that landed but reported a failure leaves the same observation in two places. */
    @Test fun theSameObservationTwiceInOneBatchIsCountedOnce() {
        val o = Observation(day, DayPart.NIGHT, mapOf("dial" to Outcome.WORKED))
        store().absorb(listOf(o, o))
        assertEquals(Tally(worked = 1), store().load().days.getValue(day).tools["dial"])
        assertEquals(1, store().load().days.getValue(day).parts[DayPart.NIGHT])
    }

    @Test fun anOlderObservationOfferedAgainLaterIsStillCountedOnce() {
        val all = List(5) { Observation(day, DayPart.NIGHT, mapOf("dial" to Outcome.WORKED)) }
        all.forEach { store().absorb(listOf(it)) }
        store().absorb(listOf(all.first()))
        assertEquals(Tally(worked = 5), store().load().days.getValue(day).tools["dial"])
    }

    @Test fun withoutTheKeyNothingIsOverwritten() {
        store().record(day, DayPart.NIGHT, mapOf("dial" to Outcome.DECLINED))
        val before = file().readBytes()
        DeviceKey.override = { null }
        assertTrue(runCatching { store().load() }.isFailure)
        assertTrue(runCatching { store().record(day, DayPart.NIGHT, emptyMap()) }.isFailure)
        assertTrue(before.contentEquals(file().readBytes()))
        DeviceKey.override = { key }
        assertEquals(1, store().load().days.size)
    }

    @Test fun clearingCountsKeepsHisDecisionsAndReopeningTouchesOnlyRefusals() {
        store().record(day, DayPart.NIGHT, mapOf("dial" to Outcome.DECLINED))
        store().rule("weak:a", OwnerRuling(Ruling.REJECTED, day))
        store().rule("weak:b", OwnerRuling(Ruling.APPROVED, day, "lesson: k"))
        store().clearCounts()
        assertTrue(store().load().days.isEmpty())
        assertEquals(2, store().load().rulings.size)
        assertEquals(1, store().reopenRejected())
        assertEquals(setOf("weak:b"), store().load().rulings.keys)
        assertEquals(0, store().reopenRejected())
    }

    private fun seen(id: String) = Observation(day, DayPart.NIGHT, mapOf("dial" to Outcome.WORKED), id)
    private fun worked() = store().load().days[day]?.tools?.get("dial")?.worked ?: 0

    /** AL-01-R3. Counts from before names were kept cannot be told apart, so of those the higher one stays. */
    @Test fun countsWithoutNamesKeepTheHigherAndNamedOnesAddUp() {
        val four = LearningDay(mapOf(DayPart.NIGHT to 4), mapOf("dial" to Tally(4)))
        val old = ExperienceState(mapOf(day to four))
        store().mergeFrom(old)
        store().absorb(listOf(seen("here")))
        val incoming = old.with(listOf(seen("there-1"), seen("there-2")))
        repeat(3) { store().mergeFrom(incoming) }
        assertEquals("the four old ones once, and three new", 7, worked())
        repeat(3) { store().mergeFrom(old) }
        assertEquals(7, worked())
    }

    /** After his order to forget, nothing comes back by itself; a copy he restores himself brings what it holds once. */
    @Test fun whatHeForgotComesBackOnlyWithACopyHeRestores() {
        store().absorb(listOf(seen("a"), seen("b")))
        val copy = store().load()
        store().clearCounts()
        store().absorb(listOf(seen("a")))
        assertEquals("offered again", 0, worked())
        repeat(2) { store().mergeFrom(copy) }
        assertEquals(2, worked())
    }

    @Test fun restoreAddsWhatIsMissingAndNeverLowersACountOrChangesARulingThatIsHere() {
        store().record(day, DayPart.NIGHT, mapOf("dial" to Outcome.DECLINED))
        store().rule("weak:a", OwnerRuling(Ruling.REJECTED, day))
        val incoming = ExperienceState(
            mapOf(day to LearningDay(tools = mapOf("dial" to Tally(9))), day.minusDays(1) to LearningDay()),
            mapOf("weak:a" to OwnerRuling(Ruling.APPROVED, day, "k"), "weak:b" to OwnerRuling(Ruling.REJECTED, day)))
        assertEquals(2, store().mergeFrom(incoming))
        assertEquals(Tally(worked = 9, declined = 1), store().load().days.getValue(day).tools["dial"])
        assertEquals(Ruling.REJECTED, store().load().rulings.getValue("weak:a").ruling)
        assertEquals(0, store().mergeFrom(incoming))
    }
}
