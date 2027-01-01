package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.proof
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentAnswersTest {
    private val rows = listOf(
        row("today", due = TODAY), row("late", PromiseKind.OWED_TO_OWNER, TODAY.minusDays(2)),
        row("waits").with { it.copy(needs = setOf("late")) },
        row("asked").with { it.copy(suggestion = CommitmentSuggestion(CommitmentStage.FULFILLED, proof(), null)) },
        row("done").copy(status = PromiseStatus.DONE, counterpartyName = "Rami", counterpartyAddress = "r@example.test")
            .with { it.copy(stage = CommitmentStage.FULFILLED, history = listOf(CommitmentChange(2, NOW,
                CommitmentStage.FULFILLED, CommitmentActor.EVIDENCE, proof()))) })
    private val state = CommitmentState().report(CommitmentSource.GMAIL, SourceOutcome.UNAVAILABLE, NOW)
        .let { it.copy(settings = it.settings.copy(sources = it.settings.sources - CommitmentSource.FILES)) }
    private val register = CommitmentAnswers.Register(rows, emptyList(), state, NOW)

    private fun ids(view: CommitmentAnswers.View, who: String = ""): Set<String> {
        val list = CommitmentAnswers.answer(view, who, register).getJSONArray("commitments")
        return List(list.length()) { list.getJSONObject(it).getString("id") }.toSet()
    }

    @Test fun eachQuestionGetsExactlyItsCommitments() {
        assertEquals(setOf("today", "late"), ids(CommitmentAnswers.View.TODAY))
        assertEquals(setOf("late"), ids(CommitmentAnswers.View.OVERDUE))
        assertEquals(setOf("late"), ids(CommitmentAnswers.View.OWED_TO_ME))
        assertEquals(setOf("today", "waits", "asked"), ids(CommitmentAnswers.View.I_OWE))
        assertEquals(setOf("waits"), ids(CommitmentAnswers.View.BLOCKED))
        assertEquals(setOf("asked"), ids(CommitmentAnswers.View.NEEDS_REVIEW))
        assertEquals(setOf("done"), ids(CommitmentAnswers.View.FINISHED))
        assertEquals(setOf("done"), ids(CommitmentAnswers.View.PERSON, "rami"))
        assertEquals(4, ids(CommitmentAnswers.View.ALL).size)
        assertTrue(ids(CommitmentAnswers.View.CONFLICTS).isEmpty())
        assertTrue(ids(CommitmentAnswers.View.PERSON, "nobody").isEmpty())
    }

    @Test fun evidenceHistoryAndUncheckedSourcesAreAlwaysThere() {
        val answer = CommitmentAnswers.answer(CommitmentAnswers.View.HISTORY, "Rami", register)
        val item = answer.getJSONArray("commitments").getJSONObject(0)
        assertEquals("message_done", item.getJSONObject("source").getString("message"))
        assertEquals("Received, thank you.", item.getJSONArray("history").getJSONObject(0)
            .getJSONObject("evidence").getString("quote"))
        assertEquals("UNAVAILABLE", answer.getJSONObject("sources").getJSONObject("GMAIL").getString("state"))
        assertEquals("OFF", answer.getJSONObject("sources").getJSONObject("FILES").getString("state"))
        assertEquals("NEVER", answer.getJSONObject("sources").getJSONObject("CHATS").getString("state"))
        assertEquals("Thu 24 Dec 2026, 10:00 AM", answer.getString("as_of"))
        val asked = CommitmentAnswers.answer(CommitmentAnswers.View.NEEDS_REVIEW, "", register)
            .getJSONArray("commitments").getJSONObject(0)
        assertEquals("FULFILLED", asked.getJSONObject("possible_change").getString("to"))
    }
    @Test fun aMissingLinkIsDisclosedInTheBlockedCommitmentReport() {
        val missing = row("fixture").with { it.copy(needs = setOf("missing-fixture")) }
        val only = CommitmentAnswers.Register(listOf(missing), emptyList(), state, NOW)
        val report = CommitmentAnswers.answer(CommitmentAnswers.View.BLOCKED, "", only)
        assertEquals(1, report.getInt("count"))
        val item = report.getJSONArray("commitments").getJSONObject(0)
        assertEquals("missing-fixture", item.getJSONArray("missing_prerequisites").getString(0))
    }
}
