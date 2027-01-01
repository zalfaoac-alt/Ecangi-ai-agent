package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class CommitmentStateTest {
    @Test fun progressChoicesAndReportsSurvive() {
        val state = CommitmentState(CommitmentSettings(daysBefore = 2),
            mapOf("box" to CommitmentState.MailProgress(NOW, listOf(MailWindow(1, 2), MailWindow(3, 4)))),
            mapOf("t" to "m"), mapOf("f" to "1:2"), 5, 6, 7, "2026-12-24", setOf("k"))
            .report(CommitmentSource.GMAIL, SourceOutcome.PARTIAL, NOW, 3)
        assertEquals(state, CommitmentState.decode(JSONObject(CommitmentState.encode(state).toString())))
        assertEquals(SourceReport(SourceOutcome.PARTIAL, NOW, 3), state.reports[CommitmentSource.GMAIL])
    }

    @Test fun longListsKeepTheNewest() {
        val many = (1..900).associate { "thread$it" to "mark" }
        val kept = CommitmentState.decode(CommitmentState.encode(CommitmentState(threads = many))).threads
        assertEquals(800, kept.size)
        assertEquals("thread900", kept.keys.last())
    }

    @Test fun whatIsStillToRepeatSurvives() {
        val state = CommitmentState(mail = mapOf("box" to CommitmentState.MailProgress(NOW,
            listOf(MailWindow(1, 2, tries = 1)), from = 1)), chatsFrom = 4, tries = mapOf("a" to "2"),
            health = CommitmentHealth(NOW, setOf(CommitmentHealth.Problem.NOT_SHOWN), 1, 1, "2026-12-24"),
            chatsOwed = 7, chatsKnown = 8)
        assertEquals(state, CommitmentState.decode(JSONObject(CommitmentState.encode(state).toString())))
    }
}
