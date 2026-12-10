package org.ecangi.agent.iaaa.phone

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import org.ecangi.agent.iaaa.execution.StepVerifier

class PhoneLaunchEvidenceTest {
    @Test fun onlyAFreshMatchingEventCompletesAnActiveTicket() {
        val p = WindowLaunchProbe()
        val t = p.begin("com.whatsapp", 1000)!!
        assertNull(p.begin("com.whatsapp", 1001))
        p.observe("com.whatsapp", 999, 1001)
        p.observe("com.android.chrome", 1001, 1002)
        p.observe("com.whatsapp", 1003, 1002)
        assertFalse(t.observed.isCompleted)
        p.observe("com.whatsapp", 1003, 1004)
        assertTrue(t.observed.isCompleted)
        p.end(t)
        assertFalse(p.expects("com.whatsapp"))
    }

    @Test fun expiredAndClearedTicketsNeverProvideFreshEvidence() {
        val p = WindowLaunchProbe()
        val t = p.begin("com.whatsapp", 1000)!!
        p.observe("com.whatsapp", 1001, 2501)
        assertFalse(t.observed.isCompleted)
        p.clear()
        assertTrue(t.observed.isCompleted)
        val next = p.begin("com.whatsapp", 3000)!!
        p.observe("com.whatsapp", 1001, 3001)
        assertFalse(next.observed.isCompleted)
        p.end(next)
    }

    @Test fun forgedEffectOrWrongTargetNeverCountsAsVerified() {
        val raw = JSONObject(PhoneLaunchReceipt.create("WhatsApp message", true))
        assertEquals(StepVerifier.Status.EXECUTED, StepVerifier.verify("compose_message", true, raw.toString()).status)
        assertEquals(StepVerifier.Status.UNCONFIRMED, StepVerifier.verify("dial", true, raw.toString()).status)
        raw.put("effect_verified", true)
        assertEquals(StepVerifier.Status.UNCONFIRMED, StepVerifier.verify("compose_message", true, raw.toString()).status)
    }

    @Test fun theSamePhoneActionCannotBeClaimedTwiceInOneTurn() {
        val owner = PhoneIntents.Owner("Test")
        assertTrue(owner.claimPhoneHandoff("compose_message"))
        assertFalse(owner.claimPhoneHandoff("compose_message"))
        assertTrue(owner.claimPhoneHandoff("dial"))
        assertTrue(PhoneIntents.Owner("New request").claimPhoneHandoff("compose_message"))
    }
}
