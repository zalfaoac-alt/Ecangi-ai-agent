package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.learning.CountedIds
import org.ecangi.agent.iaaa.learning.DayPart
import org.ecangi.agent.iaaa.learning.ExperienceState
import org.ecangi.agent.iaaa.learning.LearningDay
import org.ecangi.agent.iaaa.learning.Outcome
import org.ecangi.agent.iaaa.learning.OwnerRuling
import org.ecangi.agent.iaaa.learning.Ruling
import org.ecangi.agent.iaaa.learning.Tally
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals.Status
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

class LearningRestoreRowsTest {
    @get:Rule val tmp = TemporaryFolder()
    private object NoSettings : BackupExtras.SettingsAccess {
        override fun read(store: String, key: String): Any? = null
        override fun writeIfAbsent(store: String, key: String, value: Any) = false
    }
    private val day = LocalDate.of(2026, 12, 22)
    private val state = ExperienceState(
        mapOf(day to LearningDay(mapOf(DayPart.NIGHT to 2), mapOf("dial" to Tally(1, 0, 1)))),
        mapOf("declined:dial" to OwnerRuling(Ruling.APPROVED, day, "lesson: abc")))

    @Test fun decisionsAndLearningNeverShareAName() {
        val rows = decided(mapOf("TOOL_FAILURE:x" to Status.APPROVED), state)
        assertEquals(5, rows.size)
        assertEquals("APPROVED", rows["TOOL_FAILURE:x"])
        assertTrue(rows.keys.containsAll(listOf("learning-count:$day:NIGHT",
            "learning-count:$day:dial:declined", "learning-ruling:declined:dial")))
        assertEquals(rows, decided(mapOf("TOOL_FAILURE:x" to Status.APPROVED), state.copy()))
    }

    @Test fun learningTravelsInTheBackupAndAnOlderBackupStillRestores() {
        val source = BackupExtras.Stores.of(tmp.newFolder(), NoSettings)
        source.learning.record(day, DayPart.NIGHT, mapOf("dial" to Outcome.WORKED))
        source.learning.record(day, DayPart.NIGHT, mapOf("dial" to Outcome.DECLINED))
        source.learning.rule("declined:dial", OwnerRuling(Ruling.APPROVED, day, "lesson: abc"))
        val exported = JSONObject(BackupExtras.export(source).toString())
        val parsed = requireNotNull(BackupExtras.parse(exported))
        assertEquals(state, parsed.learning.copy(counted = CountedIds()))
        assertEquals("what was counted travels too", source.learning.load().counted, parsed.learning.counted)
        assertTrue(!parsed.empty)
        val dest = BackupExtras.Stores.of(tmp.newFolder(), NoSettings)
        BackupExtras.restore(dest, parsed)
        BackupExtras.restore(dest, parsed)
        assertEquals(parsed.learning, dest.learning.load())
        assertEquals(parsed.decided(), dest.decided())
        val legacy = JSONObject(exported.toString()).apply { remove("learning") }
        assertEquals(ExperienceState(), requireNotNull(BackupExtras.parse(legacy)).learning)
    }

    /** The real restore check: the higher count stays, what is missing is added, and a loss is reported. */
    @Test fun theRestoreCheckProvesTheLearningSectionAndNoticesALoss() {
        val source = BackupExtras.Stores.of(tmp.newFolder(), NoSettings)
        for (d in 0L..1L) source.learning.record(day.minusDays(d), DayPart.NIGHT, mapOf("dial" to Outcome.WORKED))
        val dir = tmp.newFolder()
        val dest = BackupExtras.Stores.of(dir, NoSettings)
        dest.learning.record(day, DayPart.MORNING, mapOf("dial" to Outcome.DECLINED))
        repeat(2) { dest.learning.record(day, DayPart.EVENING, mapOf("dial" to Outcome.WORKED)) }
        val parsed = requireNotNull(BackupExtras.parse(JSONObject(BackupExtras.export(source).toString())))
        val input = MemoryRestoreInput(
            org.json.JSONArray(), JSONObject(), emptyList(), org.json.JSONArray(), null, parsed)
        val facts = FactStore(java.io.File(dir, "facts.json"))
        val actual = MemoryRestoreVerification.Actual(facts, JSONObject(), emptyList(), emptyList(), null, dest)
        val baseline = MemoryRestoreVerification.Baseline.capture(actual)
        assertEquals("his night, and all of the day before", listOf("decisions (3)"),
             MemoryRestoreVerification.verify(input, actual, baseline).missing)
        BackupExtras.restore(dest, parsed)
        val result = MemoryRestoreVerification.verify(input, actual, baseline)
        assertEquals(emptyList<String>(), result.missing)
        assertEquals("three counts added, the higher one kept", 3 to 1, result.restored to result.preserved)
        assertEquals(Tally(worked = 2, declined = 1), dest.learning.load().days.getValue(day).tools["dial"])
        dest.learning.clearCounts()
        assertEquals(listOf("decisions (4)"), MemoryRestoreVerification.verify(input, actual, baseline).missing)
    }
}
