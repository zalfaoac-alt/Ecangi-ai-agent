package org.ecangi.agent.iaaa.foresight

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ForecastTest {
    private fun f(chance: Double, end: Forecast.End = Forecast.End.OPEN, id: String = "a") =
        Forecast(id, "Will it rain?", "rain is measured", chance, said = 10, due = 100, estimates = listOf(chance),
            end = end)

    @Test fun whatWasSaidBeforeStaysWhenTheChanceChanges() {
        val later = f(0.3).revised(0.6, listOf(0.6), 20)
        assertEquals(listOf(Forecast.Said(10, 0.3)), later.earlier)
        assertEquals(0.6 to 20L, later.chance to later.said)
    }

    @Test fun aDayWithoutProofIsLookedAtAgainForAWeekAndThenHeIsAsked() {
        var now = f(0.5)
        repeat(6) { now = now.unseen(1_000L); assertEquals(Forecast.End.OPEN, now.end) }
        assertEquals(1_000L + Forecast.DAY, now.lookAt)
        assertEquals(Forecast.End.UNCLEAR, now.unseen(2_000L).end)
        assertFalse(now.unseen(2_000L).decided)
    }

    @Test fun accuracyIsMeasuredAgainstWhatHappenedAndOnlyClaimedWhenEnoughIsDecided() {
        val good = List(10) { f(0.9, Forecast.End.YES, "y$it") } + List(10) { f(0.1, Forecast.End.NO, "n$it") }
        val score = ForecastScore.of(good + f(0.5) + f(0.5, Forecast.End.UNCLEAR, "u"))
        assertEquals(20, score.decided)
        assertEquals(0.01, score.miss, 1e-9)
        assertTrue(score.known)
        assertFalse(ForecastScore.of(good.drop(1)).known)
        assertEquals(listOf(10 to 0, 90 to 100), score.bands.map { it.saidPercent to it.happenedPercent })
        assertEquals(ForecastScore.COIN, ForecastScore.of(listOf(f(0.5, Forecast.End.YES))).miss, 1e-9)
        assertEquals(1, ForecastScore.of(listOf(f(1.0, Forecast.End.YES))).bands.size)
    }

    @Test fun separateEstimatesAreJoinedByTheirOdds() {
        assertEquals(0.5, Estimates.joined(listOf(0.2, 0.8)), 1e-9)
        assertEquals(0.7, Estimates.joined(listOf(0.7)), 1e-9)
        assertTrue(Estimates.joined(listOf(0.9, 0.99)) > 0.94)   // the plain mean would be 0.945 and hide the sure one
        assertTrue(Estimates.joined(listOf(0.0, 1.0)) in 0.49..0.51)
    }

    @Test fun whatIsSavedIsReadBackWholeAndAMalformedCopyIsRefused() {
        val all = listOf(f(0.3).revised(0.6, listOf(0.5, 0.7), 20).settled(true, "proof", 30), f(0.1, id = "b")
            .unseen(5))
        assertEquals(all, ForecastCodec.decode(JSONArray(ForecastCodec.encode(all).toString())))
        listOf("\"chance\":0.6" to "\"chance\":6", "\"id\":\"b\"" to "\"id\":\"a\"", "\"id\":\"b\"" to "\"id\":\"\"")
            .forEach { (from, to) ->
            val bad = ForecastCodec.encode(all).toString().replaceFirst(from, to)
            assertThrows(to, Exception::class.java) { ForecastCodec.decode(JSONArray(bad)) }
        }
    }

    /**
     * Dot D6-04: a number alone says too little: how sure it is, what the first word was worth, and what no skill at
     * all would score.
     */
    @Test fun theErrorComesWithItsMarginAndWithWhatNoSkillWouldScore() {
        val rows = List(15) { f(0.9, Forecast.End.YES, "y$it").copy(earlier = listOf(Forecast.Said(1, 0.5))) } +
            List(5) { f(0.9, Forecast.End.NO, "n$it") }
        val s = ForecastScore.of(rows)
        assertEquals(0.21, s.miss, 1e-9)
        assertEquals(0.75 * 0.25, s.usual, 1e-9)
        assertEquals((15 * 0.25 + 5 * 0.81) / 20, s.first, 1e-9)
        assertEquals(1.96 * 0.8 * Math.sqrt(0.1875 * 20 / 19) / Math.sqrt(20.0), s.margin, 1e-9)
        assertEquals(0.0, ForecastScore.of(emptyList()).margin, 0.0)
    }

    /** Dot M6-03, 04, 05, 07. */
    @Test fun theBandsTheRoundingAndTheEndsAreExact() {
        val s = ForecastScore.of(listOf(f(0.19, Forecast.End.NO, "a"), f(0.2, Forecast.End.NO, "b"),
            f(0.39, Forecast.End.YES, "c"), f(0.4, Forecast.End.YES, "d")))
        assertEquals(listOf(0 to 1, 20 to 2, 40 to 1), s.bands.map { it.from to it.count })
        assertEquals("a mean, not the worst one", (0.19 * 0.19 + 0.2 * 0.2 + 0.61 * 0.61 + 0.6 * 0.6) / 4, s.miss, 1e-9)
        assertEquals(listOf(50, 49), listOf(0.495, 0.494).map(ForecastScore::percent))
        assertEquals("nothing is ever wholly sure", 0.01, Estimates.joined(listOf(0.0)), 1e-9)
    }
}
