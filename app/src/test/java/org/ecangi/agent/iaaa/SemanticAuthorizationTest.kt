package org.ecangi.agent.iaaa

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** C4 third audit (production path RunPolicy.autoApproves): an altered estimate, sign or subject must never save silently. */
class SemanticAuthorizationTest {
    private fun silent(question: String, key: String, value: String) =
        RunPolicy(question).autoApproves("remember", JSONObject().put("key", key).put("value", value))

    @Test fun legitimateOwnerStatementsStillSaveSilently() {
        assertTrue(silent("Remember that my car is blue", "car", "my car is blue"))
        assertTrue(silent("Remember that my budget is estimated at 100 USD", "budget", "my budget is estimated at 100 USD"))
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

    @Test fun aNegationStillBlocksSilentSaving() {
        assertFalse(silent("Remember that my car is not blue", "car", "my car is blue"))
    }
}
