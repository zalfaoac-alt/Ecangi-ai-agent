package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceNoteTest {
    private fun line(type: String, status: AnswerSourceFlow.Status) = AnswerSourceFlow.Line("t", status, type = type)

    @Test fun onlyLinesWithoutASourceCount() {
        val supported = AnswerSourceFlow.Status.SUPPORTED
        val lines = listOf(
            line("fact", supported), line("analysis", supported), line("calc", AnswerSourceFlow.Status.UNVERIFIED),
            line("fact", AnswerSourceFlow.Status.UNVERIFIED), line("fact", AnswerSourceFlow.Status.LINKED_UNSUPPORTED)
        )
        assertEquals(2, SourceNote.unverified(lines))
        assertEquals(0, SourceNote.unverified(emptyList()))
    }
}
