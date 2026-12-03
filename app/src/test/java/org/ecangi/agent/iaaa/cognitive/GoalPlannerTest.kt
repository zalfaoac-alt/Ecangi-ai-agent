package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.cite.EvidenceScope
import org.junit.Assert.*
import org.junit.Test

class GoalPlannerTest {
    private fun plan(q: String, attachment: String? = null, context: List<Pair<String, String>> = emptyList()) =
        TurnUnderstanding.resolvePrompt(q, attachment != null, context, EvidenceScope.resolve(q), attachment)

    @Test fun retainsAllDependentGoalsAndDoesNotConflateThemWithToolPermission() {
        val result = plan("Read inventory.xlsx, then calculate the total, then draft a note.")
        assertEquals(listOf("READ_FILE", "CALCULATE", "DRAFT"), result.goals.map { it.intent.name })
        assertEquals(listOf(false, true, true), result.goals.map { it.afterPrevious })
        assertEquals(listOf("read_document", "arithmetic"), result.tools)
        assertEquals("ANSWER", result.route.name)
        assertTrue(result.hint(setOf("read_document", "arithmetic"))!!.contains("not permissions"))
    }

    @Test fun independentLocalGoalsDoNotTurnIntoWebResearch() {
        val result = plan("Open Notes and explain how an alarm works.")
        assertEquals(listOf("PHONE","EXPLAIN"), result.goals.map { it.intent.name })
        assertEquals(listOf(false,false), result.goals.map { it.afterPrevious })
        assertEquals(listOf("open_app"), result.tools)
        assertEquals("ACT", result.route.name)
    }

    @Test fun explicitCorrectionStopsBrowsingAndConflictRequiresClarification() {
        val result = plan("Look up today's price.\nCorrection: do not browse.\nCalculate 15 × 3.")
        assertEquals("ANSWER", result.route.name)
        assertEquals(listOf("arithmetic"), result.tools)
        assertEquals(EvidenceScope.SUPPLIED, EvidenceScope.resolve("Look up today's price.\nCorrection: do not browse."))
        assertTrue(result.contradiction)
        val conflict = plan("Eb3at la Karim w ma teb3at la Karim.")
        assertEquals("CLARIFY", conflict.route.name)
        assertTrue(conflict.contradiction)
        assertTrue(conflict.tools.isEmpty())
    }

    @Test fun aWrongFileAndADanglingChoiceAreNotSubstitutedByDataOrWeb() {
        assertEquals("CLARIFY", plan("Read folder-list.xlsx only.","wrong.pdf").route.name)
        assertEquals("CLARIFY", plan("وما رأيك بالخيار اللي بعده؟").route.name)
        assertEquals("EXPLAIN", plan("Explain PDF. Ignore the attached file.", "private.pdf").intent.name)
    }

    @Test fun arabiziResearchKeepsTheLaterTranslationGoal() {
        val q = "Fattesh 3a l maw2e3 l rasmi 3a se3at l markaz, ba3den targem l natije lal anglais."
        val result = plan(q)
        assertEquals(listOf("FACT","TRANSLATE"), result.goals.map { it.intent.name })
        assertTrue(result.goals.last().afterPrevious)
        assertEquals("RESEARCH", result.route.name)
    }
}
