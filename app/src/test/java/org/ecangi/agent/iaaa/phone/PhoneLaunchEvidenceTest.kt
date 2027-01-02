package org.ecangi.agent.iaaa.phone

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject
import org.ecangi.agent.iaaa.execution.StepVerifier

class PhoneLaunchEvidenceTest {
    @Test fun theSamePhoneActionCannotBeClaimedTwiceInOneTurn() {
        val owner = PhoneIntents.Owner("Test")
        assertTrue(owner.claimPhoneHandoff("compose_message"))
        assertFalse(owner.claimPhoneHandoff("compose_message"))
        assertTrue(owner.claimPhoneHandoff("dial"))
        assertTrue(PhoneIntents.Owner("New request").claimPhoneHandoff("compose_message"))
    }
}
