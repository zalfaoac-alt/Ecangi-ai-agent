package org.ecangi.agent.cleanv2.voice

import org.ecangi.agent.cleanv2.voice.DictationPlan.Trouble
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationPlanTest {
    @Test fun thePhonesOwnModelComesFirstThenTheNetworkThenTheLanguageWithoutItsCountry() = assertEquals(
        listOf(Attempt("ar-LB", true), Attempt("ar-LB", false), Attempt("ar", false)),
        DictationPlan.attempts("ar-LB", strictLocal = false))

    @Test fun strictLocalModeNeverLetsTheSoundLeaveThePhone() {
        val ways = DictationPlan.attempts("ar-LB", strictLocal = true, worked = Attempt("ar-LB", false))
        assertEquals(listOf("ar-LB", "ar"), ways.map { it.tag })
        assertTrue(ways.all { it.onPhoneOnly && it.preferOffline })
    }

    @Test fun theWayThatLastGaveWordsGoesFirstAndTheOthersStay() {
        val worked = Attempt("ar", false)
        val ways = DictationPlan.attempts("ar-LB", false, worked)
        assertEquals(worked, ways.first())
        assertEquals(3, ways.size)
        assertEquals("a way of another language is not used", Attempt("fr-FR", true),
            DictationPlan.attempts("fr-FR", false, worked).first())
    }

    @Test fun everyRecognizerErrorHasItsMeaning() {
        assertEquals(listOf(Trouble.QUIET, Trouble.QUIET), listOf(6, 7).map(DictationPlan::trouble))
        assertEquals(setOf(Trouble.CONNECTION), listOf(1, 2, 4).map(DictationPlan::trouble).toSet())
        assertEquals(setOf(Trouble.LANGUAGE), listOf(12, 13).map(DictationPlan::trouble).toSet())
        assertEquals(Trouble.PERMISSION, DictationPlan.trouble(9))
        assertEquals(setOf(Trouble.PASSING), listOf(3, 5, 8, 10, 11, 99).map(DictationPlan::trouble).toSet())
    }
}
