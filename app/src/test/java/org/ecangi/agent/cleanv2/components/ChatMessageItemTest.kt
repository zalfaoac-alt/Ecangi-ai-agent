package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatMessageItemTest {
    @Test fun userMessageIsOutgoing() {
        val message = ChatMessage("user", "Hello", 1234L)
        assertTrue(isUserMessage(message))
        assertEquals(1234L, message.timestamp)
        assertEquals("Hello", message.content)
    }

    @Test fun interruptedRequestKeepsItsUserMessageAndDoesNotClaimNoActionRan() {
        val message = ChatMessage("user", "send a message", 1)
        val retry = org.ecangi.agent.cleanv2.SendPlan.interrupted(listOf(message))!!
        assertTrue(isUserMessage(retry.message))
        assertEquals("Request interrupted", org.ecangi.agent.cleanv2.SendPlan.interruptedLabel(retry.message.content))
        assertNotEquals(org.ecangi.agent.cleanv2.SendPlan.notSentLabel(retry.message.content),
            org.ecangi.agent.cleanv2.SendPlan.interruptedLabel(retry.message.content))
    }

    @Test fun assistantMessageIsNotOutgoing() {
        assertFalse(isUserMessage(ChatMessage("assistant", "Answer", 25L)))
    }

    @Test fun evidenceExportShowsTypesQuotesLinksBasisAndReasons() {
        val id = "123e4567-e89b-12d3-a456-426614174000"
        val lines = listOf(
            org.ecangi.agent.iaaa.AnswerSourceFlow.Line(
                "The data are publicly available.",
                org.ecangi.agent.iaaa.AnswerSourceFlow.Status.SUPPORTED,
                id, "The data are publicly available."),
            org.ecangi.agent.iaaa.AnswerSourceFlow.Line(
                "2 * 3 = 6", org.ecangi.agent.iaaa.AnswerSourceFlow.Status.SUPPORTED,
                type = "calc", expression = "2 * 3", result = 6.0),
            org.ecangi.agent.iaaa.AnswerSourceFlow.Line(
                "Analysis is supported.",
                org.ecangi.agent.iaaa.AnswerSourceFlow.Status.SUPPORTED,
                type = "analysis", basis = listOf(0, 1)),
            org.ecangi.agent.iaaa.AnswerSourceFlow.Line(
                "An unsupported conclusion.",
                org.ecangi.agent.iaaa.AnswerSourceFlow.Status.UNVERIFIED,
                reason = "number_not_in_basis", type = "analysis")
        )
        val exported = speaking("ar") { buildEvidenceExport(lines, "fallback",
            mapOf(id to "https://example.org/page")) }
        org.junit.Assert.assertTrue(exported.contains("https://example.org/page"))
        org.junit.Assert.assertTrue(exported.contains("basis (0-based): 0, 1"))
        org.junit.Assert.assertTrue(exported.contains("الاقتباس: The data"))
        org.junit.Assert.assertTrue(exported.contains("النوع: calc"))
        org.junit.Assert.assertTrue(exported.contains("number_not_in_basis"))
        org.junit.Assert.assertTrue(exported.contains("العملية: 2 * 3"))
    }

    @Test fun copyWithSourcesIsOfferedOnlyWhereThereAreSources() {
        val fact = org.ecangi.agent.iaaa.AnswerSourceFlow.Line("a",
            org.ecangi.agent.iaaa.AnswerSourceFlow.Status.SUPPORTED, "id", "a")
        org.junit.Assert.assertTrue(hasSources(null, listOf(fact)))
        org.junit.Assert.assertFalse(hasSources(null, listOf(fact.copy(sourceId = null))))
        org.junit.Assert.assertFalse(hasSources(null, null))
    }

    @Test fun onlyAnalysisAndFactsAppearInVisibleMessage() {
        val lines = listOf(
            org.ecangi.agent.iaaa.AnswerSourceFlow.Line("hidden calculation",
                org.ecangi.agent.iaaa.AnswerSourceFlow.Status.SUPPORTED, type = "calc"),
            org.ecangi.agent.iaaa.AnswerSourceFlow.Line("visible analysis",
                org.ecangi.agent.iaaa.AnswerSourceFlow.Status.SUPPORTED, type = "analysis"))
        org.junit.Assert.assertEquals("visible analysis", visibleEvidence(lines))
        org.junit.Assert.assertFalse(shouldShowTimestamp(false))
        org.junit.Assert.assertTrue(shouldShowTimestamp(true))
    }
}
