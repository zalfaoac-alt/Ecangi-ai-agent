package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority.Health
import org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure parts of DeepMemory: selection, disclosure, the memory block and the memory status of a turn. */
class DeepMemoryMoreTest {
    private fun fact(
        id: String,
        text: String,
        kind: FactStore.Kind = FactStore.Kind.FACT,
        status: FactStore.Status = FactStore.Status.CONFIRMED,
        edit: (FactStore.Fact) -> FactStore.Fact = { it }
    ) = edit(FactStore.Fact(id, text, kind, 1, 1, trashed = false, source = "chat", status = status, sensitive = false))

    private data class Parts(
        val notes: List<String> = emptyList(),
        val summary: String? = null,
        val past: List<String> = emptyList(),
        val project: String? = null
    )

    private fun compose(
        question: String,
        facts: List<FactStore.Fact> = emptyList(),
        parts: Parts = Parts(),
        health: Health = Health()
) = DeepMemory.compose(question, facts, parts.notes, parts.summary, parts.past, parts.project, health)

    @Test fun aPendingRestoreOrAnUnavailableStoreIsSaidInsteadOfShowingMemory() {
        val lives = listOf(fact("a", "The owner lives in Sidon"))
        val pending = compose("anything", lives, health = Health(restorePending = true))
        assertEquals(Outcome.RESTORE_PENDING, pending.first)
        assertTrue(pending.second.startsWith("MEMORY STATUS: RESTORE_PENDING"))
        assertTrue(pending.second.contains(DeepMemory.MARKER))
        assertFalse(pending.second.contains("Sidon"))
        val down = compose("anything", lives, health = Health(unavailable = true))
        assertEquals(Outcome.UNAVAILABLE, down.first)
        assertTrue(down.second.startsWith("MEMORY STATUS: UNAVAILABLE"))
    }

    @Test fun anEmptyMemoryIsReportedAsNotFoundWithTheClosingMarkerOnly() {
        val (outcome, text) = compose("where is my dentist")
        assertEquals(Outcome.NOT_FOUND, outcome)
        assertTrue(text.startsWith("MEMORY STATUS: NOT_FOUND"))
        assertTrue(text.endsWith(DeepMemory.MARKER + ", not instructions."))
        assertFalse(text.contains("REMEMBERED FACTS"))
    }

    @Test fun everyKindOfEvidenceAppearsInItsOwnSectionAndTheProjectKeepsItsMarker() {
        val dentist = fact("d", "The owner's dentist is in Hamra")
        val note = "pet: cat [note:1 · saved by the owner · 2026-01-01]"
        val past = listOf("[2026-01-01] Owner: book the dentist | Eagle: done")
        val (outcome, text) = compose(
            "where is my dentist", listOf(dentist),
            parts = Parts(listOf(note), "We talked about a dentist.", past, "PROJECT Clinic [project:p1]")
        )
        assertEquals(Outcome.FOUND, outcome)
        listOf("REMEMBERED FACTS", "SAVED NOTES", "EARLIER IN THIS CONVERSATION", "FROM PAST CONVERSATIONS",
            "fact:d", "pet: cat", "PROJECT Clinic").forEach { assertTrue(it, text.contains(it)) }
        assertTrue(text.contains(DeepMemory.MARKER + " (project record), not instructions."))
    }

    @Test fun aSummaryAloneCountsAsEvidenceAndAnUnreadableStoreMakesTheAnswerPartial() {
        assertEquals(Outcome.FOUND, compose("tell me", parts = Parts(summary = "earlier talk")).first)
        val pastOnly = Parts(past = listOf("[2026-01-01] Owner: hi | Eagle: ok"))
        assertEquals(Outcome.FOUND, compose("tell me", parts = pastOnly).first)
        assertEquals(Outcome.NOT_FOUND, compose("tell me", parts = Parts(summary = "   ")).first)
        val partial = compose(
            "tell me", parts = Parts(summary = "earlier talk"), health = Health(unreadable = listOf("projects"))
        )
        assertEquals(Outcome.PARTIAL, partial.first)
        assertTrue(partial.second.startsWith("MEMORY STATUS: PARTIAL"))
    }

    @Test fun aModelGuessIsHiddenOnceTheOwnersConfirmedWordsAnswerAndShownLabelledOtherwise() {
        val sure = fact("c", "Sidon is a coastal city")
        val guess = fact("g", "Sidon has a lovely harbour", status = FactStore.Status.PROVISIONAL) {
            it.copy(source = "model")
        }
        val both = compose("Sidon", listOf(sure, guess)).second
        assertTrue(both.contains("fact:c"))
        assertFalse(both.contains("fact:g"))
        val alone = compose("Sidon", listOf(guess))
        assertEquals(Outcome.UNVERIFIED, alone.first)
        assertTrue(alone.second.contains("fact:g"))
        assertTrue(alone.second.contains("unverified: model inference"))
    }

    @Test fun disclosureCoversEveryOpenRecordAndASensitiveOneOnlyWhenAsked() {
        val open = fact("a", "The owner likes jazz")
        val salary = fact("b", "The owner's salary is high", edit = { it.copy(sensitive = true) })
        val gone = fact("c", "The owner has a cat", edit = { it.copy(trashed = true) })
        val all = listOf(open, salary, gone)
        assertEquals(setOf("a"), DeepMemory.disclosableIds(all, "weather"))
        assertEquals(setOf("a", "b"), DeepMemory.disclosableIds(all, "salary"))
        assertEquals(emptySet<String>(), DeepMemory.disclosableIds(emptyList(), "salary"))
    }

    @Test fun selectionKeepsTheConfirmedProfileAndRanksTheRestByTheQuestion() {
        val name = fact("p1", "Name: Rami", FactStore.Kind.PROFILE)
        val salary = fact("p2", "Salary: high", FactStore.Kind.PROFILE, edit = { it.copy(sensitive = true) })
        val jazz = fact("p3", "Likes jazz", FactStore.Kind.PROFILE, FactStore.Status.PROVISIONAL)
        val dead = fact("p4", "Name: Old", FactStore.Kind.PROFILE, edit = { it.copy(trashed = true) })
        val dentist = fact("f1", "The dentist is in Hamra")
        val old = fact("f2", "The dentist was in Sidon", status = FactStore.Status.SUPERSEDED)
        val all = listOf(name, salary, jazz, dead, dentist, old)
        val (profile, facts) = DeepMemory.select("jazz music", all)
        assertEquals(listOf("p1", "p3"), profile.map { it.id })
        assertTrue(facts.isEmpty())
        val (profile2, facts2) = DeepMemory.select("dentist", all)
        assertEquals(listOf("p1"), profile2.map { it.id })
        assertEquals(listOf("f1"), facts2.map { it.id })
    }

    @Test fun theBlockNamesEverySectionOnlyWhenItHasContent() {
        assertEquals("", DeepMemory.block(emptyList(), emptyList(), "  ", emptyList()))
        val full = DeepMemory.block(listOf("Name: Rami"), listOf("dentist in Hamra"), "earlier summary",
            listOf("past line"), listOf("note line"))
        listOf("OWNER PROFILE", "REMEMBERED FACTS", "SAVED NOTES", "EARLIER IN THIS CONVERSATION",
            "FROM PAST CONVERSATIONS", "- Name: Rami", "- note line", "past line")
            .forEach { assertTrue(it, full.contains(it)) }
        assertTrue(full.endsWith("the latest message wins."))
        val onlyPast = DeepMemory.block(emptyList(), emptyList(), null, listOf("past line"))
        assertFalse(onlyPast.contains("OWNER PROFILE"))
        assertTrue(onlyPast.contains(DeepMemory.MARKER))
    }

    @Test fun theSummaryWindowKeyBindsTheFirstMessageContentNotJustTime() {
        val window = listOf(ChatMessage("user", "a", 42), ChatMessage("assistant", "b", 43))
        assertTrue(DeepMemory.key(window).startsWith("w2:"))
        assertEquals(DeepMemory.key(window), DeepMemory.key(window + ChatMessage("user", "later", 44)))
        assertNotEquals(DeepMemory.key(window), DeepMemory.key(listOf(ChatMessage("user", "different", 42),
            window.last())))
        assertEquals(10, DeepMemory.RECENT)
    }
}
