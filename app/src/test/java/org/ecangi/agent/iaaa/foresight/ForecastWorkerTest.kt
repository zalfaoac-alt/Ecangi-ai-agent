package org.ecangi.agent.iaaa.foresight

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForecastWorkerTest {
    private fun f(id: String, lookAt: Long, end: Forecast.End = Forecast.End.OPEN) = Forecast(
        id, "q", "y", 0.8, 1, lookAt, end = end)

    @Test fun theNextLookIsTheEarliestOpenOne() {
        assertEquals(20L, ForecastWorker.next(listOf(f("a", 30), f("b", 20), f("c", 5, Forecast.End.YES))))
        assertNull(ForecastWorker.next(listOf(f("c", 5, Forecast.End.UNCLEAR))))
    }

    @Test fun heHearsWhatHappenedAndWhatWasSaidAndAccuracyOnlyWhenKnown() {
        val none = ForecastScore.of(emptyList())
        assertNull(ForecastWorker.words(f("a", 1), none, ""))
        val no = ForecastWorker.words(f("a", 1, Forecast.End.NO), none, "The law was not published.")!!
        assertTrue(no, "The law was not published." in no && "80" in no && "0.25" !in no)
        assertTrue("0.25" in ForecastWorker.words(f("a", 1, Forecast.End.YES), ForecastScore(20, 0.1, emptyList()),
            "x")!!)
        assertNotEquals(no, ForecastWorker.words(f("a", 1, Forecast.End.UNCLEAR), none, ""))
    }
}
