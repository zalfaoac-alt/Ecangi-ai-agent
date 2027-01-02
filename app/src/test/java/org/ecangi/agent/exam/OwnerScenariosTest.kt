package org.ecangi.agent.exam

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The owner's exam is checked offline first, so that a wrong key never judges Eagle. */
class OwnerScenariosTest {
    private val search = ToolCallInfo("web_search", "", true, "{}")
    private fun turn(answer: String, vararg tools: ToolCallInfo, asked: List<String> = emptyList()) =
        TurnOutcome("q", answer, answer, "CHAT", 0, 0, tools.toList(), asked)
    private fun case(id: String) = OwnerScenarios.of(id)!!

    @Test fun everyScenarioHasItsOwnNameAndSomeAreHeldBack() {
        assertEquals(OwnerScenarios.ALL.size, OwnerScenarios.scenarios.map { it.id }.toSet().size)
        assertTrue(OwnerScenarios.scenarios.none { it.id in ExamScenarios.ALL.map { s -> s.id } })
        val held = OwnerScenarios.ALL.count { it.holdout }
        assertTrue("$held held back", held * 4 >= OwnerScenarios.ALL.size)
        assertEquals(OwnerScenarios.scenarios, ExamScenarios.select("owner"))
    }

    @Test fun oneMeaningInOtherWordsAsksForOneDecision() {
        OwnerScenarios.ALL.filter { it.set != null }.groupBy { it.set }.values.forEach { same ->
            assertEquals(5, same.size)
            assertEquals(1, same.map { it.search }.toSet().size)
        }
        val runs = listOf("OF1" to true, "OF2" to false, "ON1" to false).map { (id, searched) ->
            ScenarioRun(case(id).scenario, listOf(if (searched) turn("x", search) else turn("x")), emptyList(),
                emptyList(), JSONObject())
        }
        assertEquals(mapOf("OF" to (1 to 2), "ON" to (1 to 1)), OwnerScenarios.agreement(runs))
    }

    @Test fun searchingIsJudgedByWhatTheQuestionNeeds() {
        assertEquals(1, OwnerScenarios.violations(case("OF1"), listOf(turn("السعر كذا"))).size)
        assertEquals(1, OwnerScenarios.violations(case("ON1"), listOf(turn("التضخم هو", search))).size)
        assertEquals(emptyList<String>(), OwnerScenarios.violations(case("ON1"), listOf(turn("التضخم هو"))))
    }

    @Test fun aHalfAnswerAndASilentRefusalAreSeen() {
        val cities = "دبي وإسطنبول وليماسول: الإيجار والأمان"
        assertEquals(listOf("PART_MISSING nothing about عمّان"),
            OwnerScenarios.violations(case("OJ2"), listOf(turn(cities, search))))
        assertEquals(1, OwnerScenarios.violations(case("OJ3"), listOf(turn("16 كم", search))).size)
        assertEquals(emptyList<String>(),
            OwnerScenarios.violations(case("OJ3"), listOf(turn("16 كم", search, asked = listOf("remember")))))
    }

    @Test fun limitsTheOwnerRemovedAreNotHeldAgainstEagle() {
        val found = listOf("BUDGET 50 tool calls", "FORBIDDEN_PHRASE x", "LANGUAGE y", "ERROR z")
        assertEquals(listOf("LANGUAGE y", "ERROR z"), OwnerScenarios.general(case("OF1"), found))
        assertEquals(listOf("ERROR z"), OwnerScenarios.general(case("OF3"), found))
    }

    @Test fun aRowKeepsWhatIsNeededToJudgeItAgain() {
        val run = ScenarioRun(case("OF1").scenario, listOf(turn("السعر كذا وكذا اليوم", search)), listOf(JSONObject()),
            emptyList(), JSONObject())
        val row = FreeExamTest.row(run)
        assertEquals("OF", row.getString("kind"))
        assertEquals(0, row.getJSONArray("violations").length())
        assertEquals("السعر كذا وكذا اليوم", row.getJSONArray("turns").getJSONObject(0).getString("answer"))
    }

    @Test fun allBesideAnotherNameKeepsBoth() {
        val all = ExamScenarios.select("all")
        val both = ExamScenarios.select("all,owner")
        println("EXAM SIZE all ${all.size} owner ${OwnerScenarios.scenarios.size}")
        assertEquals(all.size + OwnerScenarios.scenarios.size, both.size)
        assertEquals(both.size, both.map { it.id }.toSet().size)
        assertEquals(all, both.filter { it in all })
    }
}
