package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.cite.EvidenceScope
import org.ecangi.agent.iaaa.cite.ResearchNeed
import org.ecangi.agent.iaaa.cognitive.TurnUnderstanding.Context
import org.ecangi.agent.iaaa.cognitive.TurnUnderstanding.Intent
import org.ecangi.agent.iaaa.cognitive.TurnUnderstanding.Route
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class TurnUnderstandingTest {
    private fun plan(text: String, history: Boolean = false) = TurnUnderstanding.resolve(text, false, false, history)

    @Test fun defaultsToNoActionForAnInquiryOrAnUnspecifiedReference() {
        assertNotEquals(Route.ACT, plan("How does an alarm work?").route)
        assertNotEquals(Route.ACT, plan("Don't set a timer today.").route)
        assertNotEquals(Route.ACT, plan("Never open a map to cafés near me.").route)
        assertNotEquals(Route.ACT, plan("My alarm rang twice this morning.").route)
        assertNotEquals(Route.ACT, plan("Do you know how to message people on WhatsApp?").route)
        assertNotEquals(Route.ACT, plan("A new restaurant opened near me.").route)
        assertEquals(Route.CLARIFY, plan("وماذا عن الحل الثاني؟").route)
        assertEquals(Route.CLARIFY, plan("And the next option?").route)
        assertEquals(Context.EARLIER, plan("And the next option?", history = true).context)
    }

    @Test fun externalNumbersPrecedeArithmeticWhileSuppliedInputStaysLocal() {
        val outside = plan("Calculate the cost for 4 adults using the latest rate according to the park service.")
        assertEquals(Route.RESEARCH, outside.route)
        assertEquals(listOf("web_search", "read_web_page", "arithmetic"), outside.tools)
        val local = plan("Calculate 31 × 6 without using the internet.")
        assertEquals(Route.ANSWER, local.route)
        assertEquals(listOf("arithmetic"), local.tools)
    }

    @Test fun requestsForACalculatorAreRecognizedAcrossDifferentWording() {
        val prompts = listOf(
            "لدينا ٦ رفوف فيها ٩ قطع لكل رف. اعتمد على الأعداد وحدها واستخدم الحاسبة.",
            "Two boxes list 6 and 9 pieces. Use a calculator from these numbers alone.",
            "Avec la calculatrice et seulement les chiffres fournis, traite 6 lots de 9 pièces.",
            "3enna 6 sessions w 9 minutes kel marra. Sta3mel el calculator mn hal ar2am bas."
        )
        prompts.forEach { assertEquals(it, listOf("arithmetic"), plan(it).tools) }
        assertNotEquals(Intent.CALCULATE, plan("Which scientific calculator has the longest warranty?").intent)
        assertTrue(plan("Calculate 42 plus 18 without using a calculator.").tools.isEmpty())
    }

    @Test fun directTranslationsAndFilesDoNotInvokeResearchCorrection() {
        val translated = plan("How do I say “thank you very much” in Arabic?")
        assertEquals(Intent.TRANSLATE, translated.intent)
        assertEquals(ResearchNeed.Route.CHAT, translated.orchestratorRoute())
        val file = plan("Please read field-notes.txt and summarize it.")
        assertEquals(Intent.READ_FILE, file.intent)
        assertEquals(listOf("read_document"), file.tools)
        assertEquals(ResearchNeed.Route.CHAT, file.orchestratorRoute())
    }

    @Test fun theDeepResearchEntryPointKeepsDraftsLocalAndRetainsRealAnalysis() {
        val draft = "I need a draft invitation for our study group."
        assertFalse(TurnUnderstanding.shouldRunDeepResearch(draft))
        assertEquals(0, TurnUnderstanding.deepSystem(draft, JSONArray()).length())
        assertTrue(TurnUnderstanding.shouldRunDeepResearch("Study the current evidence on insulation demand."))
        val supplied = "Analyse only the supplied table A, B, C."
        assertFalse(TurnUnderstanding.shouldRunDeepResearch(supplied))
        assertFalse(TurnUnderstanding.shouldRunDeepResearch("حلل فوائد إعادة التدوير. لا تفتّش."))
        assertEquals(1, TurnUnderstanding.deepSystem(supplied, JSONArray()).length())
    }

    @Test fun firstTurnGuidanceUsesOnlyOfferedToolsWithoutClaimingAuthorization() {
        val context = listOf("user" to "Please compare the routes", "assistant" to """{"mode":"research"}""")
        val ask = "And the next option?"
        val plan = TurnUnderstanding.resolvePrompt(ask, false, context, EvidenceScope.DEFAULT)
        assertEquals(Route.RESEARCH, plan.route)
        assertEquals(ResearchNeed.Route.RESEARCH_STRONG, plan.orchestratorRoute())
        val words = JSONArray()
        plan.addHint(words, setOf("web_search", "read_web_page")) { true }
        assertTrue(words.getJSONObject(0).getString("content").contains("web_search then read_web_page"))
        val narrowed = JSONArray()
        plan.addHint(narrowed, setOf("web_search", "read_web_page")) { it != "read_web_page" }
        assertFalse(narrowed.getJSONObject(0).getString("content").contains("web_search"))
        assertTrue(narrowed.getJSONObject(0).getString("content").contains("earlier turns"))
    }
}
