package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The check of whether a report answered everything he asked: the model's word alone is never enough. */
class ResearchGoalAssessmentTest {
    private val page = "123e4567-e89b-12d3-a456-426614174001"
    private val quote = "Alpha advertises a research analyst position."
    private val question = "List jobs and compare salaries."
    private val report = """{"mode":"research","answer":"$quote [1]","citations":[{"n":1,"sourceId":"$page","quote":"$quote"}]}"""
    private val read = ToolExecutionRecord("r", "read_web_page", true, JSONObject().put("success", true)
        .put("httpCode", 200)
        .put("url", "https://fixture.example/jobs").put("sourceId", page).put("text", quote).toString())

    private fun review(reply: String?, text: String = report) = runBlocking {
        ResearchGoalAssessment.review(object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) = ModelTurn(reply)
        }, question, text, listOf(read)).result
    }
    private fun goals(all: Boolean, vararg rows: String) = """{"allExplicitGoalsAccountedFor":$all,"goals":[${rows.joinToString(",")}]}"""
    private val jobs = """{"requestQuote":"List jobs","status":"covered","answerQuote":"$quote [1]","citations":[1]}"""

    @Test fun aGoalTheReportMissedIsNamed() {
        val result = review(goals(true, jobs, """{"requestQuote":"compare salaries","status":"missing"}"""))
        assertEquals(ResearchGoalAssessment.Status.INCOMPLETE, result.status)
        assertEquals(listOf("compare salaries"), result.missing)
    }

    @Test fun aCoveredGoalNeedsARealPassageWithItsSource() {
        assertEquals(ResearchGoalAssessment.Status.ASSESSED, review(goals(true, jobs)).status)
        assertEquals(ResearchGoalAssessment.Status.NOT_ASSESSED,
            review(goals(true, jobs.replace("Alpha", "Beta"))).status)
        assertEquals(ResearchGoalAssessment.Status.NOT_ASSESSED,
            review(goals(true, jobs.replace("List jobs", "Book a flight"))).status)
    }

    @Test fun noUsableReplyMeansNotAssessedNeverComplete() {
        listOf(null, "", "fine", goals(false, jobs), goals(true)).forEach {
            assertEquals(ResearchGoalAssessment.Status.NOT_ASSESSED, review(it).status)
        }
        assertEquals(ResearchGoalAssessment.Status.NOT_ASSESSED, review(goals(true, jobs), "no citations").status)
    }

    @Test fun aSecondReportReplacesTheFirstOnlyWhenItCoversMore() {
        fun missing(vararg goals: String) =
            ResearchGoalAssessment.Result(ResearchGoalAssessment.Status.INCOMPLETE, goals.toList(), goals = 2)
        assertTrue(missing("a").improves(missing("a", "b")))
        assertFalse(missing("a", "b").improves(missing("a", "b")))
        assertFalse(missing("c").improves(missing("a", "b")))
        fun whole(goals: Int) = ResearchGoalAssessment.Result(ResearchGoalAssessment.Status.ASSESSED, goals = goals)
        assertTrue(whole(2).improves(missing("a")))
        // GPT, 31 Dec 14:10: a newer report that answers the missing goal but drops the one it had is no improvement.
        assertFalse(whole(1).improves(missing("a")))
    }

    /** GPT, 31 Dec 14:25: the same goal in another case, spacing or full stop is the same goal. */
    @Test fun aGoalQuotedInAnotherFormIsStillHisGoalButTheEvidenceStaysExact() {
        listOf("list jobs", "List  jobs", "List jobs.", "LIST JOBS").forEach {
            assertEquals(it, ResearchGoalAssessment.Status.ASSESSED, review(goals(true, jobs.replace("List jobs", it)))
                .status)
        }
        listOf(" ", "...").forEach {
            assertEquals(ResearchGoalAssessment.Status.NOT_ASSESSED, review(goals(true, jobs.replace("List jobs", it)))
                .status)
        }
        assertEquals("one goal cannot be counted twice", ResearchGoalAssessment.Status.NOT_ASSESSED,
            review(goals(true, jobs, jobs.replace("List jobs", "list jobs."))).status)
        assertEquals(ResearchGoalAssessment.Status.NOT_ASSESSED,
            review(goals(true, jobs.replace("$quote [1]", quote.lowercase() + " [1]"))).status)
        assertEquals(1, review(goals(true, jobs)).goals)
    }
}
