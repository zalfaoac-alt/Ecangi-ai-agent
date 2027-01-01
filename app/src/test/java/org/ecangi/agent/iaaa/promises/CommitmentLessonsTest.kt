package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.cognitive.Lessons
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentLessonsTest {
    private fun entry(text: String, basis: Lessons.Basis, at: Long) = SovereignMemory.Entry("id$at", Lessons.key(text),
        Lessons.value(text, Lessons.Kind.CORRECTION, basis, "his words"), at)

    @Test fun onlyCorrectionsAboutReadingTeachSomething() {
        assertTrue("is not a commitment" in checkNotNull(
            CommitmentLessons.of(row("a1"), CommitmentOwner.Action.NOT_A_COMMITMENT)))
        assertTrue("the other person" in checkNotNull(
            CommitmentLessons.of(row("a1"), CommitmentOwner.Action.WRONG_SIDE)))
        assertNull(CommitmentLessons.of(row("a1"), CommitmentOwner.Action.DONE))
    }

    @Test fun hisRulesAndTheseCorrectionsAreUsedButNotOtherGuesses() {
        val correction = checkNotNull(CommitmentLessons.of(row("a1"), CommitmentOwner.Action.NOT_A_COMMITMENT))
        val note = CommitmentLessons.note(listOf(
            entry("Dana is my accountant", Lessons.Basis.STATED, 1), entry(correction, Lessons.Basis.INFERRED, 3),
            entry("he may like short answers", Lessons.Basis.INFERRED, 2),
            SovereignMemory.Entry("x", "birthday", "in May", 9)))
        assertEquals(listOf("- $correction", "- Dana is my accountant"), note.lines())
    }

    @Test fun aQuotedSentenceIsLeftOutWhereOnlyHisOwnWordsMayGo() {
        val correction = checkNotNull(CommitmentLessons.of(row("a1"), CommitmentOwner.Action.WRONG_SIDE))
        assertEquals("- Dana is my accountant", CommitmentLessons.note(listOf(
            entry("Dana is my accountant", Lessons.Basis.STATED, 1), entry(correction, Lessons.Basis.STATED, 3)), true))
    }

    @Test fun theNoteStaysSmall() {
        val many = (1L..50L).map { entry("rule number $it " + "about this ".repeat(20), Lessons.Basis.STATED, it) }
        val note = CommitmentLessons.note(many)
        assertTrue(note.length < 1700)
        assertTrue("rule number 50 " in note)
        assertFalse("rule number 1 " in note)
    }
}
