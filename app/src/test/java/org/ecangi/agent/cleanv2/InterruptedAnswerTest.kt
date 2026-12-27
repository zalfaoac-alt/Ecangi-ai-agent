package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** STR-07, STR-14: the words already written stay, and are never taken for a finished answer. */
class InterruptedAnswerTest {
    @Test fun whatWasWrittenStaysAndIsMarkedInTheLanguageOfTheQuestion() {
        val kept = InterruptedAnswer.of("  بداية القصة ", "اكتب لي قصة")!!
        assertEquals("assistant", kept.role)
        assertEquals("بداية القصة", kept.content)
        assertEquals("توقّف الجواب هنا قبل أن يكتمل، ولم يُراجَع.", kept.unverifiedLabel)
        assertEquals("The answer stopped here, unfinished and unchecked.", InterruptedAnswer.label("write a story"))
    }

    @Test fun nothingWrittenLeavesNothing() = assertNull(InterruptedAnswer.of(" \n", "q"))

    @Test fun theMarkSurvivesSaving() {
        val kept = InterruptedAnswer.of("half", "write")!!
        val loaded = ChatHistoryManager.deserialize(ChatHistoryManager.serialize(
            listOf(ChatSession("s", "t", listOf(kept), 1))))
        assertEquals(kept, loaded.single().messages.single())
    }
}
