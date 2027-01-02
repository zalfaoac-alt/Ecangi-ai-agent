package org.ecangi.agent.iaaa.research

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What he is told about a research that was handed to the background. */
class ResearchBackgroundHandoffTest {
    private val id = "123e4567-e89b-12d3-a456-426614174000"
    private fun words(question: String, scheduled: Boolean) = JSONObject(ResearchBackgroundHandoff.respond(question,
        ResearchScheduleReceipt(id, scheduled)).text).getString("answer")

    @Test fun onlyAConfirmedScheduleIsAnnouncedAndInHisLanguage() {
        assertTrue(words("ابحث بعمق في فرص العمل", true).contains("جُدول"))
        assertTrue(words("ابحث بعمق في فرص العمل", false).contains("لم يتأكد"))
        assertTrue(words("Research jobs in Beirut", true).contains("saved and scheduled"))
        assertTrue(words("Research jobs in Beirut", false).contains("unconfirmed"))
    }

    @Test fun theReceiptNamesTheTaskAndNeverClaimsAFinishedResearch() {
        val record = ResearchBackgroundHandoff.respond("Research jobs", ResearchScheduleReceipt(id, true))
            .toolResults.single()
        val output = JSONObject(record.output)
        assertTrue(record.success)
        assertEquals(id, output.getString("taskId"))
        assertEquals(false, output.getBoolean("researchCompleted"))
        assertFalse(ResearchBackgroundHandoff.respond("Research jobs", null).toolResults.single().success)
    }

    @Test fun onlyAConfirmedScheduleIsCheckedAsDone() {
        fun verdict(scheduled: Boolean) = ResearchBackgroundHandoff.respond("Research jobs",
            ResearchScheduleReceipt(id, scheduled)).toolResults.single().actionVerdict!!.status
        assertEquals(org.ecangi.agent.iaaa.execution.StepVerifier.Status.VERIFIED, verdict(true))
        assertEquals(org.ecangi.agent.iaaa.execution.StepVerifier.Status.UNCONFIRMED, verdict(false))
    }
}
