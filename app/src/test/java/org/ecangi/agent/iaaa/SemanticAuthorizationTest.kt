package org.ecangi.agent.iaaa

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** C4 third audit (production path RunPolicy.autoApproves): an altered estimate, sign or subject must never save
 * silently. */
class SemanticAuthorizationTest {
    private fun silent(question: String, key: String, value: String) =
        RunPolicy(question).autoApproves("remember", JSONObject().put("key", key).put("value", value))

    @Test fun legitimateOwnerStatementsStillSaveSilently() {
        assertTrue(silent("Remember that my car is blue", "car", "my car is blue"))
        assertTrue(silent("Remember that my budget is estimated at 100 USD", "budget",
            "my budget is estimated at 100 USD"))
    }

    @Test fun anEstimateIsNotDroppedFromTheStatement() {
        assertFalse(silent("Remember my budget is estimated at 100 USD", "budget", "budget of 100 USD"))
    }

    @Test fun aSignIsNotChanged() {
        assertFalse(silent("Remember my balance is negative 5 USD", "balance", "my balance is positive 5 USD"))
    }

    @Test fun aSubjectIsNotChanged() {
        assertFalse(silent("Remember my sister has a car", "car", "my car"))
    }

    @Test fun theAuditorsExactProbesAreRefused() {
        assertFalse(silent("Remember estimated budget of 100 USD", "budget", "budget of 100 USD"))
        assertFalse(silent("Remember negative balance of 5 USD", "balance", "positive balance of 5 USD"))
        assertFalse(silent("Remember my sister has a car", "car", "my car"))
        assertFalse("a time is not cut", silent("Remember the meeting is at 9:30", "meeting", "meeting at 9"))
    }

    @Test fun oneWholeClauseOfSeveralMaySaveAlone() {
        assertTrue(silent("Remember my car is blue and my bike is red", "bike", "my bike is red"))
        assertFalse("a clause cut in half", silent("Remember my car is dark blue and my bike is red", "car",
            "my car is blue"))
    }

    @Test fun aNumericalSignIsPartOfTheValue() {
        assertFalse(silent("Remember my balance is -5 USD", "balance", "my balance is +5 USD"))
        assertFalse("sign dropped", silent("Remember my balance is -5 USD", "balance", "my balance is 5 USD"))
        assertFalse("sign added", silent("Remember my balance is 5 USD", "balance", "my balance is -5 USD"))
        assertTrue(silent("Remember my balance is -5 USD", "balance", "my balance is -5 USD"))
        assertTrue("a date's hyphens are not signs", silent("Remember the meeting is on 2026-12-07", "meeting",
            "meeting on 2026-12-07"))
    }

    @Test fun anAlternativeIsNotAConfirmedStatement() {
        assertFalse(silent("Remember my car is blue or green", "car", "my car is blue"))
        assertFalse("ar", silent("تذكر أن سيارتي زرقاء أو خضراء", "سيارتي", "سيارتي زرقاء"))
        assertFalse("fr", silent("Retiens que ma voiture est bleue ou verte", "voiture", "ma voiture est bleue"))
        assertTrue(silent("Remember my car is blue or green", "car", "my car is blue or green"))
    }

    @Test fun aNegationStillBlocksSilentSaving() {
        assertFalse(silent("Remember that my car is not blue", "car", "my car is blue"))
    }
}
