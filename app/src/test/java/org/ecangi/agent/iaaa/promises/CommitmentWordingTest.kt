package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.R
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class CommitmentWordingTest {
    private val names = R.string::class.java.fields.filter { it.type == Int::class.java }
        .associate { it.getInt(null) to it.name }
    private val wording = CommitmentWording { "${names[it]} %1\$s %2\$s %3\$s".trimSlots(it) }

    /** Three slots for the lines that take three values, none for plain labels. */
    private fun String.trimSlots(id: Int): String {
        val name = names.getValue(id)
        val slots = when {
            name.startsWith("commit_line") -> 3
            name == "commit_conflict_day" || name == "commit_conflict_calendar" -> 2
            name.startsWith("commit_conflict") || name.startsWith("commit_brief_") -> 1
            else -> 0
        }
        return split(' ').take(slots + 1).joinToString(" ")
    }

    @Test fun aQuotedSentenceIsNeverExpandedAsAFormat() {
        val tricky = row("a1", due = TODAY).copy(what = "Pay %3\$s and 100%.")
        assertEquals("commit_line_mine Dana Pay %3\$s and 100%. Thu 24 Dec", wording.line(tricky))
    }

    @Test fun everyKindHasItsOwnWords() {
        fun <T> distinct(values: List<T>, say: (T) -> String) = assertEquals(values.size, values.map(say).toSet().size)
        distinct(CommitmentNotices.Kind.entries) { wording.notice(CommitmentNotices.Notice(row("a1"), it)) }
        distinct(CommitmentConflicts.Kind.entries) {
            wording.conflict(CommitmentConflicts.Conflict(it, listOf(row("a1", due = TODAY)), "Dentist"))
        }
        distinct(CommitmentSource.entries, wording::source)
        distinct(SourceOutcome.entries, wording::outcome)
        distinct(CommitmentPace.entries, wording::pace)
    }

    @Test fun theBriefingNamesWhatWasNotChecked() {
        val timed = row("late", PromiseKind.OWED_TO_OWNER, TODAY.minusDays(1)).with {
            it.copy(timing = it.timing.copy(time = LocalTime.of(15, 30)))
        }
        val state = CommitmentState().report(CommitmentSource.FILES, SourceOutcome.UNAVAILABLE, NOW)
        val text = wording.briefing(CommitmentBriefing.of(listOf(timed), emptyList(), state, NOW)).lines()
        assertEquals("commit_brief_late 1", text.first())
        assertTrue(text.any { "Wed 23 Dec, 3:30 PM" in it })
        assertEquals("commit_brief_unchecked commit_source_files", text.last())
        assertEquals("promises_no_due", wording.due(row("a1")))
    }
}
