package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.ecangi.agent.exam.ExamScenarios

class ResearchNeedTest {
    @Test fun multilingualResearchAndDirectCases() {
        val cases = listOf(
            "What is the population of Lebanon?" to true,
            "Who is the current president?" to true,
            "Compare Beirut and Paris" to true,
            "When was the treaty signed?" to true,
            "What is the world record?" to true,
            "Hello!" to false,
            "Write a story about 2025" to false,
            "What is gravity?" to false,
            "Who are you?" to false,
            "كم عدد سكان لبنان؟" to true,
            "من هو الرئيس الحالي؟" to true,
            "قارن أسعار التفاح والكرز" to true,
            "مرحبا" to false,
            "ترجم هذا النص" to false,
            "ما هو الذكاء الاصطناعي؟" to false,
            "Combien coûte le produit ?" to true,
            "Quel est le président actuel ?" to true,
            "Comparez les deux pays" to true,
            "Bonjour!" to false,
            "Traduis ce texte" to false,
            "Qu'est-ce que la gravité ?" to false,
            "And Sidon?" to true
        )
        cases.forEach { (question, expected) ->
            assertEquals(question, expected, ResearchNeed.requiresResearch(question))
        }
    }
    private fun checkExamLanguage(language: String) {
        val scenarios = ExamScenarios.ALL.filter { it.lang == language }
        org.junit.Assert.assertTrue(scenarios.isNotEmpty())
        scenarios.forEach { scenario ->
            val expected = scenario.mode == "research"
            scenario.turns.forEachIndexed { index, turn ->
                // A turn with an attached document is routed as ATTACHMENT, exactly as the orchestrator does.
                val route = ResearchNeed.route(turn.text, turn.attachment != null, false)
                assertEquals("${scenario.id} turn ${index + 1}: ${turn.text}", expected,
                    route == ResearchNeed.Route.RESEARCH_STRONG || route == ResearchNeed.Route.RESEARCH_WEAK)
            }
        }
    }

    @Test fun arabicExamPrompts() = checkExamLanguage("ar")
    @Test fun englishExamPrompts() = checkExamLanguage("en")
    @Test fun frenchExamPrompts() = checkExamLanguage("fr")

    @Test fun arithmeticAndMemoryAreDirect() {
        listOf("What is 2 + 3?", "احسب 5 × 4", "Calcule 8 / 2",
            "Remember that my son's name is Sami.", "What is my son's name?",
            "احفظ اسم ابني", "Souviens-toi de mon prénom").forEach {
            assertEquals(it, false, ResearchNeed.requiresResearch(it))
        }
    }

    @Test fun factualCorrectionsWithoutQuestionsRequireResearch() {
        listOf("That is wrong", "This is not correct", "That is incorrect",
            "I think it was earlier", "Actually, it was different",
            "هذا خطأ", "هذا غير صحيح", "ليس صحيحاً", "أظن أنه مختلف",
            "C'est faux", "C'est incorrect", "Je pense que c'était avant",
            "En fait, c'était différent",
            "هذا الرقم خطأ، مساحة لبنان 20 ألف كيلومتر مربع",
            "No, I think it was 1946.").forEach {
            assertEquals(it, true, ResearchNeed.requiresResearch(it))
        }
    }

    @Test fun correctionWordsInExplicitWritingOrTranslationStayDirect() {
        listOf("Translate this: that is wrong", "اكتب قصة عن خطأ", "Traduis ce texte: c'est faux").forEach {
            assertEquals(it, false, ResearchNeed.requiresResearch(it))
        }
    }

    @Test fun taskRoutes() {
        assertEquals(ResearchNeed.Route.CLARIFY, ResearchNeed.route("هل انت على اطلاع بما يجري الان", false, false))
        assertEquals(ResearchNeed.Route.CLARIFY, ResearchNeed.route("Are you aware of what is happening now?", false,
            false))
        assertEquals(ResearchNeed.Route.RESEARCH_STRONG,
            ResearchNeed.route("ما آخر أخبار الانتخابات في لبنان؟", false, false))
        assertEquals(ResearchNeed.Route.ATTACHMENT, ResearchNeed.route("اقرأ الملف", true, false))
        assertEquals(ResearchNeed.Route.ATTACHMENT, ResearchNeed.route(
            "lis le fichier et cherche la population de Lyon", true, false))
        assertEquals(ResearchNeed.Route.RESEARCH_STRONG, ResearchNeed.route("وصيدا؟", false, true))
        assertEquals(ResearchNeed.Route.RESEARCH_WEAK, ResearchNeed.route("Why do birds migrate?", false, false))
        assertEquals(ResearchNeed.Route.CHAT, ResearchNeed.route("Hello!", false, false))
    }

    @Test fun attachmentAfterNewsResearchStaysAnAttachmentTask() {
        assertEquals(ResearchNeed.Route.ATTACHMENT, ResearchNeed.route("اقرأ الملف", true, true))
        assertEquals(ResearchNeed.Route.ATTACHMENT, ResearchNeed.route("What is the budget?", true, true))
    }

    @Test fun deepRequestWithoutNumbersOrQuestionMarkIsResearched() {
        assertEquals(ResearchNeed.Route.RESEARCH_STRONG, ResearchNeed.route(
            "ادرس فرص العمل لشخص يتقن العربية والإنجليزية والفرنسية في لبنان عن بُعد، وأعطني استنتاجات غير تقليدية",
            false, false))
        assertEquals(ResearchNeed.Route.RESEARCH_STRONG,
            ResearchNeed.route("Analyze remote work options for trilingual people in Lebanon", false, false))
    }

    @Test fun phoneRequestsAreNotResearch() {
        assertEquals(ResearchNeed.Route.CHAT, ResearchNeed.route("وين أقرب صيدلية؟", false, false))
        assertEquals(ResearchNeed.Route.CHAT, ResearchNeed.route("نبهني الساعة 7 الصبح", false, false))
        assertNotEquals(ResearchNeed.Route.CHAT, ResearchNeed.route("ما هو سعر صرف الدولار اليوم في لبنان؟", false,
            false))
    }

    @Test fun onlyNearMeQuestionsSkipResearch() {
        listOf("ما هي أقرب نجمة إلى الأرض؟", "what is the nearest star to earth?", "موعد الانتخابات قريب؟",
            "How much does an alarm system cost in Lebanon?", "Call of Duty release date?").forEach {
            assertNotEquals(it, ResearchNeed.Route.CHAT, ResearchNeed.route(it, false, false))
        }
        assertEquals(ResearchNeed.Route.CHAT, ResearchNeed.route("where is the nearest ATM?", false, false))
    }
}
