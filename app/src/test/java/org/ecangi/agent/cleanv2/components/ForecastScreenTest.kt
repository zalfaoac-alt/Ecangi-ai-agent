package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.foresight.Forecast
import org.ecangi.agent.iaaa.foresight.ForecastScore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ForecastScreenTest {
    private val f = Forecast("a", "q", "y", 0.3, 1, 2, listOf("growth"), listOf("debt"), "a new law", listOf(0.3))

    @Test fun theChanceBothSidesAndWhatChangesItAreShown() {
        val all = ForecastWords.lines(f.revised(0.6, listOf(0.6), 3)).joinToString("\n")
        listOf("60%", "30%", "growth", "debt", "a new law").forEach { assertTrue(it + " in " + all, it in all) }
        assertEquals(ForecastWords.lines(f).size + 1, ForecastWords.lines(f.settled(true, "proof", 5)).size)
    }

    @Test fun accuracyIsSaidOnlyWhenEnoughIsDecided() {
        assertTrue("20" in ForecastWords.score(ForecastScore.of(listOf(f.settled(true, "p", 5)))))
        val known = ForecastWords.score(ForecastScore.of(List(20) { f.copy(id = "$it").settled(it < 6, "p", 5) }))
        assertTrue(known, "0.21" in known && "30%" in known)
    }
}
