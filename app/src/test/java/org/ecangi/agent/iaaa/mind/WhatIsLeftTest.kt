package org.ecangi.agent.iaaa.mind

import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.cite.VerificationCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatIsLeftTest {
    private val raw = """{"mode":"chat","answer":"The alarm is set.","citations":[]}"""
    private fun shown(left: List<String>) = ChatTurn.reply(AgentAnswer(raw, emptyList(), 1, left = left),
        AnswerSourceFlow(), { it })

    @Test fun theGapThatStayedStandsBelowTheAnswerOnTheScreenAndInTheSavedChat() {
        val reply = shown(listOf("the second alarm"))
        val kept = VerificationCodec.decode(reply.message.verification!!)!!.answer
        for (text in listOf(reply.message.content, reply.cited!!.answer, kept)) {
            assertTrue(text, text.startsWith("The alarm is set.") && text.trimEnd().endsWith("- the second alarm"))
            assertTrue(text, "can be wrong" in text)
        }
    }

    @Test fun nothingIsAddedWhenNothingIsLeft() {
        val text = shown(emptyList()).message.content
        assertEquals("The alarm is set.", text)
        assertFalse("⚠️" in text)
    }

    @Test fun whatWasSaidWithoutARecordIsNamedToo() = assertEquals(listOf("b", "\"I sent it.\""),
        WhatIsLeft.of(CompletionJudge.Finding(listOf("b"), listOf("I sent it." to "no tool"))))
}
