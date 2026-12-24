package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.promises.CommitmentSource
import org.ecangi.agent.iaaa.promises.CommitmentState
import org.ecangi.agent.iaaa.promises.CommitmentWording
import org.ecangi.agent.iaaa.promises.SourceOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentOverviewTest {
    private val wording = CommitmentWording { "text$it" }

    @Test fun offNeverCheckedAndFailedAreThreeDifferentAnswers() {
        val state = CommitmentState().report(CommitmentSource.GMAIL, SourceOutcome.FAILED, 1_798_000_000_000)
            .let { it.copy(settings = it.settings.copy(sources = it.settings.sources - CommitmentSource.FILES)) }
        val lines = sources(state, wording)
        assertEquals(CommitmentSource.entries.size, lines.size)
        assertTrue(lines.first().contains(wording.outcome(SourceOutcome.FAILED)))
        assertTrue(lines.first().contains(" · "))
        val files = lines[CommitmentSource.FILES.ordinal]
        assertTrue(files.endsWith(wording.outcome(SourceOutcome.OFF)))
        assertNotEquals(files.substringAfter(": "), lines[CommitmentSource.CHATS.ordinal].substringAfter(": "))
    }
}
