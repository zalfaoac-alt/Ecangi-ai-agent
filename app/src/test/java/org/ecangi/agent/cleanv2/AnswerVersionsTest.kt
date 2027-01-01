package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** CHT-13: "answer again" keeps every version; one is shown and he can step between them. */
class AnswerVersionsTest {
    private val question = ChatMessage("user", "q", 1)
    private val first = ChatMessage("assistant", "a1", 2)
    private val second = ChatMessage("assistant", "a2", 3)
    private val third = ChatMessage("assistant", "a3", 4)
    private val next = ChatMessage("user", "q2", 5)
    private val other = ChatMessage("assistant", "b", 6)
    private val chat = listOf(question, first, second, third, next, other)

    @Test fun theNewestVersionIsShownUntilHeChoosesAnother() {
        assertEquals(listOf(question, third, next, other), AnswerVersions.shown(chat, emptyMap()))
        assertEquals(listOf(question, first, next, other), AnswerVersions.shown(chat, mapOf(2L to 1)))
        assertEquals(listOf(question, third, next, other), AnswerVersions.shown(chat, mapOf(2L to 9)))
    }

    @Test fun aChatWithoutVersionsIsLeftAsItIs() {
        val plain = listOf(question, first, next, other)
        assertSame(plain, AnswerVersions.shown(plain, mapOf(2L to 1)))
        assertSame(plain, AnswerVersions.context(plain, emptyMap()))
        assertNull(AnswerVersions.place(plain, first))
    }

    @Test fun eachVersionKnowsItsPlace() {
        assertEquals(AnswerVersions.Place(2, 1, 3), AnswerVersions.place(chat, first))
        assertEquals(AnswerVersions.Place(2, 3, 3), AnswerVersions.place(chat, third))
        assertNull(AnswerVersions.place(chat, other))
        assertNull(AnswerVersions.place(chat, question))
    }

    @Test fun theNextQuestionBuildsOnWhatHeSeesButNoSavedFileIsForgotten() {
        assertEquals(listOf(question, second, next, other), AnswerVersions.context(chat, mapOf(2L to 2)))
        val file = second.copy(outputs = listOf("table.xlsx"))
        val withFile = listOf(question, first, file, third)
        assertEquals(listOf(question, file, third), AnswerVersions.context(withFile, emptyMap()))
    }

    @Test fun everyVersionSurvivesSavingAndLoading() {
        val saved = ChatHistoryManager.deserialize(ChatHistoryManager.serialize(listOf(ChatSession("s", "t", chat, 7))))
        assertEquals(chat, saved.single().messages)
        assertEquals(AnswerVersions.Place(2, 2, 3), AnswerVersions.place(saved.single().messages, second))
    }
}
