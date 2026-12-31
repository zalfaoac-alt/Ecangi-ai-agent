package org.ecangi.agent.iaaa.research

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is kept of a research request, and what is refused. */
class ResearchTaskSpecTest {
    private val turn = "123e4567-e89b-12d3-a456-426614174000"
    private fun spec(question: String = "Jobs in Beirut", subject: String = "", project: String? = null) =
        ResearchTaskSpec(turn, question, project, "a".repeat(64), subject)

    @Test fun aSavedRequestComesBackWhole() {
        listOf(spec(), spec(subject = "AI jobs in Lebanon", project = "Work")).forEach {
            assertEquals(it, ResearchTaskCodec.decode(JSONObject(ResearchTaskCodec.encode(it).toString())))
        }
    }

    @Test fun aRequestSavedBeforeSubjectsWereKeptStillOpens() {
        val old = ResearchTaskCodec.encode(spec()).apply { remove("subject") }
        assertEquals(spec(), ResearchTaskCodec.decode(JSONObject(old.toString())))
    }

    @Test fun hisWordsStayFirstAndWholeAndASubjectIsAddedOnlyWhenThereIsOne() {
        assertEquals("Jobs in Beirut", spec().request)
        assertTrue(spec("The second one", "Data analysts").request.startsWith("The second one\n"))
        assertTrue(spec("The second one", "Data analysts").request.contains("Data analysts"))
    }

    @Test fun secretsOverlongTextAndBadIdentitiesAreRefused() {
        val secret = "my password is Hunter2-Blue-77"
        assertTrue(runCatching { spec(secret) }.isFailure)
        assertTrue(runCatching { spec(subject = secret) }.isFailure)
        assertTrue(runCatching { spec("x".repeat(4001)) }.isFailure)
        assertTrue(runCatching { spec(" ") }.isFailure)
        assertTrue(runCatching { ResearchTaskSpec("turn", "Jobs", null, "a".repeat(64)) }.isFailure)
        assertTrue(runCatching { ResearchTaskSpec(turn, "Jobs", null, "token") }.isFailure)
        assertFalse(spec().toString().contains("Beirut"))
    }

    @Test fun aSubjectFromTheModelIsTakenOnlyWhenUsable() {
        assertEquals("AI jobs", researchSubject(JSONObject().put("subject", " AI jobs ")))
        assertEquals("", researchSubject(JSONObject()))
        assertEquals("", researchSubject(JSONObject().put("subject", 5)))
        assertEquals("", researchSubject(JSONObject().put("subject", "x".repeat(501))))
        assertEquals("", researchSubject(JSONObject().put("subject", "his password is Hunter2-Blue-77")))
    }

    @Test fun aReportKeepsItsOwnVerdict() {
        val report = ResearchTaskReport("Partial.", null, false)
        assertEquals(report, ResearchTaskCodec.report(JSONObject(ResearchTaskCodec.encode(report).toString())))
        assertTrue(runCatching { ResearchTaskReport("", null, true) }.isFailure)
    }
}
