package org.ecangi.agent.iaaa.brief

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.foresight.Forecast
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SelfReviewTest {
    private fun event(at: Long, key: String) = FailureLog.Event(at, FailureLog.Kind.TOOL_FAILURE, key, "example $at")
    private fun forecast(id: String, settled: Long) = Forecast(id, "q$id", "y", 0.8, 1, 2, end = Forecast.End.NO, settledAt = settled)

    @Test fun onlyWhatWasRecordedInThoseDaysIsCounted() = runBlocking {
        var days = 0
        val out = JSONObject(SelfReview { days = it
            SelfReview.Records(100, listOf(event(50, "old"), event(110, "search"), event(120, "search"), event(130, "mail")),
                listOf(forecast("a", 50), forecast("b", 150)), UsageLedger.Day(5, 100, 0, 20), mapOf("deepseek" to 1_500_000L), 3)
        }.execute(JSONObject()))
        assertEquals(7, days)
        val wrong = out.getJSONArray("went_wrong")
        assertEquals(2, wrong.length())
        assertEquals("tool_failure: search" to 2, wrong.getJSONObject(0).let { it.getString("what") to it.getInt("times") })
        assertEquals("qb", out.getJSONArray("forecasts_decided").getJSONObject(0).getString("question"))
        assertEquals(1, out.getJSONArray("forecasts_decided").length())
        assertTrue(out.getJSONObject("accuracy").getString("note").startsWith("not known yet"))
        assertEquals(120, out.getInt("words_read_and_written_tokens"))
        assertTrue(out.getJSONObject("spent_this_month").getString("deepseek").startsWith("$1.5"))
    }
}
