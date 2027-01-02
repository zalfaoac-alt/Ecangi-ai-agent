package org.ecangi.agent.iaaa.watch

import org.ecangi.agent.iaaa.watch.Watch.Say
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchTest {
    private val minute = 60_000L
    private val watch = Watch("w", "price of the phone in dollars", everyMinutes = 60)
    private fun look(value: Double?, changed: Boolean = false, tell: Boolean = false, words: String = "state $value",
        unit: String = "USD") =
        Watch.Look(WatchState(words, value, unit), changed, tell, "news $value", "proof")
    private fun Watch.then(look: Watch.Look?, now: Long = 1000) = after(look, now)

    @Test fun theFirstLookTellsWhereItStandsAndTheSameStateSaysNothing() {
        val first = watch.then(look(900.0))
        assertEquals(Say.FIRST, first.say)
        assertEquals(1000 + 60 * minute, first.watch.nextAt)
        val second = first.watch.then(look(900.0), 2000)
        assertEquals(Say.NOTHING, second.say)
        assertEquals(1, second.watch.history.size)
        assertEquals(2000L, second.watch.lookedAt)
    }

    @Test fun theNumbersDecideAndNotTheModelsOpinion() {
        val known = watch.then(look(900.0)).watch
        assertEquals("called changed, same price", Say.NOTHING, known.then(look(900.0, changed = true)).say)
        val step = known.then(look(880.0, changed = false))
        assertEquals("called unchanged, another price", Say.CHANGE, step.say)
        assertEquals(listOf(900.0, 880.0), step.watch.history.map { it.value })
        assertEquals("another unit is not a changed price", Say.NOTHING, known.then(look(3300.0, unit = "AED")).say)
    }

    @Test fun withAWishOnlyTheWishIsToldButEveryStepIsKept() {
        val wish = watch.copy(tellWhen = "below 800").then(look(900.0)).watch
        val small = wish.then(look(850.0))
        assertEquals(Say.NOTHING, small.say)
        assertEquals(850.0, small.watch.known?.value)
        assertEquals("he was last told 900", 900.0, small.watch.told?.value)
        val met = small.watch.then(look(790.0, tell = true))
        assertEquals(Say.CHANGE, met.say)
        assertEquals("not said again while nothing moves", Say.NOTHING, met.watch.then(look(790.0, tell = true)).say)
    }

    @Test fun aLookWithoutProofChangesNothingAndIsToldOnceAfterThree() {
        val known = watch.then(look(900.0)).watch
        var now = known
        val said = (1..5).map { now.then(null).also { s -> now = s.watch }.say }
        assertEquals(listOf(Say.NOTHING, Say.NOTHING, Say.CANNOT_SEE, Say.NOTHING, Say.NOTHING), said)
        assertEquals(known.known, now.known)
        assertEquals(0, now.then(look(900.0)).watch.misses)
    }

    @Test fun aSlowWatchThatSawNothingIsTriedAgainWithinTheHour() {
        assertEquals(1000 + 60 * minute, watch.copy(everyMinutes = 7 * Watch.DAY).then(null).watch.nextAt)
    }

    @Test fun whatAndroidRefusedToShowIsSaidAtTheNextLook() {
        val owed = watch.then(look(900.0)).watch.copy(owed = "it fell to 900")
        val step = owed.then(look(900.0))
        assertEquals(Say.CHANGE to "it fell to 900", step.say to step.news)
        assertEquals(Say.NOTHING, step.watch.then(look(900.0)).say)
    }

    @Test fun itEndsWhenItsTimeIsOver() {
        assertFalse(watch.copy(nextAt = 5).finished(1))
        assertTrue(watch.copy(until = 4, nextAt = 5).finished(1))
    }

    /**
     * GPT, phase 2: the last moment still belongs to the watch; one millisecond later it is over, whatever was
     * planned.
     */
    @Test fun theLastMomentStillCountsAndTheNextOneDoesNot() {
        val last = watch.copy(until = 1000, nextAt = 1000)
        assertFalse(last.finished(999))
        assertFalse(last.finished(1000))
        assertTrue(last.finished(1001))
        assertTrue(watch.copy(until = 1000, nextAt = 1001).finished(1000))
    }

    /** GPT, phase 3: a look that began in time and came back after the end is still told; then it is over. */
    @Test fun aLookThatBeganInTimeStillCounts() {
        val begun = watch.then(look(1000.0)).watch.copy(until = 1000, nextAt = 1000)
        assertFalse(begun.finished(1000))
        val late = begun.then(look(900.0), 5000)
        assertEquals(Say.CHANGE, late.say)
        assertTrue("no further look", late.watch.finished(5001))
    }

    @Test fun everyFieldSurvivesTheStore() {
        val full = watch.copy(tellWhen = "أقل", until = 9, on = false, misses = 2, turn = 4, owed = "x").then(
            look(900.5)).watch
            .copy(owed = "y", told = WatchState("كلام", null, "", 3))
        assertEquals(listOf(full, watch), WatchCodec.decode(WatchCodec.encode(listOf(full, watch))))
    }

    @Test fun ofVeryManyChangesTheFirstAndTheLatestStay() {
        var w = watch
        repeat(2100) { w = w.then(look(it.toDouble()), it + 1L).watch }
        assertEquals(listOf(0.0, 2099.0), listOf(w.history.first(), w.history.last()).map { it.value })
        assertEquals("the count is of all that happened, not of what is kept", 2099, w.changes)
        assertEquals(2000, w.history.size)
        assertEquals(2099, WatchCodec.decode(WatchCodec.encode(listOf(w))).single().changes)
    }
}
