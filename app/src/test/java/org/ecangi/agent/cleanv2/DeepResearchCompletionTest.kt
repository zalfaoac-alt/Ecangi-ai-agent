package org.ecangi.agent.cleanv2

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.AgentAnswer
import org.junit.Assert.*
import org.junit.Test

class DeepResearchCompletionTest {
    @Test fun unavailableOrThrownResearchDoesNotProduceAnAnswerOrDiscloseInternalDetails() = runBlocking {
        val failureResults = listOf<suspend () -> AgentAnswer?>(
            { null }, { error("synthetic internal record") }
        )
        failureResults.forEach { perform ->
            val error = runCatching { DeepResearchCompletion.requireReport(perform) }.exceptionOrNull()
            assertTrue(error is DeepResearchCompletion.Incomplete)
            val ar = ChatErrorText.forError(error!!, "قدّم دراسة معمّقة")
            val fr = ChatErrorText.forError(error, "Bonjour, faites une recherche approfondie")
            val en = ChatErrorText.forError(error, "An in-depth study, please")
            assertTrue(ar.contains("لم يكتمل البحث المعمّق"))
            assertTrue(fr.contains("recherche approfondie"))
            assertTrue(en.contains("not replaced with a regular answer"))
            assertFalse(listOf(ar, fr, en).any { it.contains("synthetic internal record") })
        }
    }

    @Test fun aCompletedReportAndItsOwnReceiptsArePassedThroughUnchanged() = runBlocking {
        val report = AgentAnswer("synthetic report", emptyList(), 4)
        assertSame(report, DeepResearchCompletion.requireReport { report })
    }

    @Test fun cancellationIsNotPresentedAsAResearchFailure() = runBlocking {
        val stop = CancellationException("synthetic Stop")
        val observed = runCatching { DeepResearchCompletion.requireReport { throw stop } }.exceptionOrNull()
        assertSame(stop, observed)
    }
}
