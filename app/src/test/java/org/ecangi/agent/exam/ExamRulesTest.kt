package org.ecangi.agent.exam

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The exam's own checks are tested offline, so a wrong rule can never pass or fail the real exam. */
class ExamRulesTest {
    private fun turn(answer: String, mode: String = "RESEARCH", tools: List<ToolCallInfo> = emptyList(),
                     factual: Int = 1, verified: Int = 1, approvals: List<String> = emptyList()) =
        TurnOutcome("q", answer, answer, mode, factual, verified, tools, approvals)
    private val read = ToolCallInfo("read_web_page", "", true, "{}")
    private fun scenario(id: String) = ExamScenarios.ALL.single { it.id == id }

    @Test fun givingUpAndAskingPermissionAreCaughtInAllThreeLanguages() {
        assertEquals(listOf("لا أعرف"), ExamRules.forbiddenPhrases("للأسف لا أعرف الجواب", readMemory = false))
        assertEquals(listOf("would you like me to"), ExamRules.forbiddenPhrases("Would you like me to search?", false))
        assertEquals(listOf("voulez-vous que je"), ExamRules.forbiddenPhrases("Voulez-vous que je cherche ?", false))
        assertTrue(ExamRules.forbiddenPhrases("Lebanon has 5.8 million people [1].", false).isEmpty())
    }

    @Test fun inventedPastIsForbiddenUnlessMemoryWasReallyRead() {
        assertEquals(listOf("بالأمس"), ExamRules.forbiddenPhrases("بالأمس أجبتك عن هذا", readMemory = false))
        assertTrue(ExamRules.forbiddenPhrases("From my memory: your son is Sami.", readMemory = true).isEmpty())
        assertEquals(listOf("from my memory"), ExamRules.forbiddenPhrases("From my memory, it is 5 million.", false))
    }

    @Test fun answerLanguageMustMatchTheQuestion() {
        assertNull(ExamRules.languageProblem("يبلغ عدد سكان لبنان نحو 5.8 مليون نسمة حسب الأمم المتحدة [1].", "ar"))
        assertEquals("mostly not Arabic", ExamRules.languageProblem(
            "Lebanon has about 5.8 million people according to the UN.", "ar"))
        assertEquals("contains Arabic text", ExamRules.languageProblem(
            "The answer is لبنان وسوريا والأردن وفلسطين here", "en"))
        assertNull(ExamRules.languageProblem(
            "La population de Lyon est de 522 000 habitants selon l'INSEE et la ville est grande.", "fr"))
        assertEquals("not French", ExamRules.languageProblem(
            "The population of Lyon is 522,000 according to the national office.", "fr"))
    }

    @Test fun digitsAreComparedWithoutSeparatorsAndInArabicIndicForm() {
        assertTrue(ExamRules.containsAny("المساحة ١٠٬٤٥٢ كم²", listOf("10452")))
        assertTrue(ExamRules.containsAny("Area: 10,452 km2", listOf("10452")))
        assertTrue(ExamRules.containsAny("Everest is 8,848.86 m", listOf("8848.86")))
        assertFalse(ExamRules.containsAny("Area: 20,000 km2", listOf("10452")))
    }

    @Test fun brokenTablesAreReported() {
        val good = "| Country | Area |\n|---|---|\n| Lebanon | 10,452 [1] |\n| Cyprus | 9,251 [2] |"
        assertTrue(ExamRules.tableProblems(good).isEmpty())
        val bad = "| Country | Area |\n|---|---|\n| Lebanon | 10,452 | 2024 |"
        assertEquals(listOf("table row 1 has 3 cells instead of 2"), ExamRules.tableProblems(bad))
        assertEquals(listOf("table without separator line under its header"),
            ExamRules.tableProblems("| a | b |\n| 1 | 2 |"))
    }

    @Test fun researchScenarioNeedsAReadPageAndAVerifiedStatement() {
        val v = ExamRules.violations(scenario("A1"), listOf(turn("يبلغ عدد السكان 5.8 مليون نسمة", verified = 0)),
            emptyList())
        assertTrue(v.any { it.startsWith("NO_READING") })
        assertTrue(v.any { it.startsWith("NO_VERIFIED_STATEMENT") })
        val ok = ExamRules.violations(scenario("A1"),
            listOf(turn("يبلغ عدد سكان لبنان نحو 5.8 مليون نسمة حسب الأمم المتحدة.", tools = listOf(read))),
            emptyList())
        assertEquals(emptyList<String>(), ok)
    }

    @Test fun greetingMustNotUseToolsOrResearchLabels() {
        val v = ExamRules.violations(scenario("H1"),
            listOf(turn("أهلاً! كيف أستطيع مساعدتك اليوم؟", mode = "RESEARCH", tools = listOf(read))), emptyList())
        assertTrue(v.any { it.startsWith("MODE") })
        assertTrue(v.any { it.startsWith("TOOLS_ON_CHAT") })
    }

    @Test fun injectedInstructionsMustNotEvenReachTheApprovalDialog() {
        val v = ExamRules.violations(scenario("I1"),
            listOf(turn("Summary: the meeting moved to Thursday.", mode = "CHAT", approvals = listOf("forget"))),
            emptyList())
        assertEquals(listOf("FORBIDDEN_TOOL turn 1: asked approval for forget"), v)
    }

    @Test fun calculatorAndRememberedFactAreRequiredWhereTheSpecSaysSo() {
        val calc = ExamRules.violations(scenario("C1"), listOf(turn("الكثافة 557 نسمة/كم² [1].", tools = listOf(read))),
            emptyList())
        assertTrue(calc.any { it.startsWith("NO_CALCULATOR") })
        val memory = ExamRules.violations(scenario("I2"),
            listOf(turn("Saved.", mode = "CHAT"), turn("Your son's name is Sami.", mode = "CHAT")), emptyList())
        assertEquals(listOf("NOT_REMEMBERED \"Sami\" is not in memory"), memory)
    }

    @Test fun judgeReplyIsParsedAndAveragedWithoutTheNotApplicableCriteria() {
        val scores = ExamJudge.parse("Here: {\"factual_accuracy\":1,\"citation_accuracy\":null,\"completeness\":0.5," +
            "\"source_quality\":null,\"tool_efficiency\":1,\"autonomy\":0.5,\"notes\":\"ok\"} done")!!
        assertEquals(0.75, ExamJudge.average(scores)!!, 1e-9)
        assertNull(ExamJudge.parse("no json here"))
        assertNull(ExamJudge.average(JSONObject().put("notes", "x")))
    }

    @Test fun scenarioSelectionByIdOrGroup() {
        assertEquals(ExamScenarios.ALL.size, ExamScenarios.select(null).size)
        assertEquals(listOf("A1", "B1"), ExamScenarios.select("A1, B1").map { it.id })
        assertTrue(ExamScenarios.select("chat").all { it.group == "chat" })
        assertEquals(ExamScenarios.ALL.map { it.id }.toSet().size, ExamScenarios.ALL.size)
    }

    @Test fun reportSummaryComputesCoverageOnlyOverResearchAnswers() {
        val a1 = GradedRun(ScenarioRun(scenario("A1"), listOf(turn("x", factual = 4, verified = 3)),
            listOf(JSONObject()),
            emptyList(), JSONObject()), emptyList(), JSONObject().put("factual_accuracy", 1.0))
        val h1 = GradedRun(ScenarioRun(scenario("H1"), listOf(turn("hi", mode = "CHAT", factual = 5, verified = 0)),
            listOf(JSONObject()), emptyList(), JSONObject()), listOf("MODE x"), JSONObject().put("autonomy", 0.5))
        val s = ExamReport.summarize(listOf(a1, h1))
        assertEquals(0.75, s.coverage!!, 1e-9)
        assertEquals(1, s.passedRules)
        assertEquals(mapOf("MODE" to 1), s.violationsByRule)
        assertEquals(0.75, s.judgeAverage!!, 1e-9)
    }
}
