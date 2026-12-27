package org.ecangi.agent.iaaa.phone

import org.ecangi.agent.iaaa.execution.StepVerifier.Status
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneLaunchReceiptGuardTest {
    @Test fun aSeenWindowIsExecutedButNeverClaimsTheExternalEffect() {
        val j = JSONObject(PhoneLaunchReceipt.create("WhatsApp message", seen = true))
        assertFalse(j.getBoolean("effect_verified"))
        assertEquals(Status.EXECUTED, PhoneLaunchReceipt.verdict("compose_message", j).status)
        assertEquals(Status.UNCONFIRMED,
            PhoneLaunchReceipt.verdict("compose_message",
            JSONObject(PhoneLaunchReceipt.create("WhatsApp message", false))).status)
    }

    @Test fun forgedOrMismatchedReceiptsAreNotAccepted() {
        assertTrue(PhoneLaunchReceipt.supports("dial")); assertFalse(PhoneLaunchReceipt.supports("send_email"))
        assertNull(PhoneLaunchReceipt.parse("dial", JSONObject(PhoneLaunchReceipt.create("maps", true))))
        val claimed = JSONObject(PhoneLaunchReceipt.create("dialer", true)).put("effect_verified", true)
        assertNull(PhoneLaunchReceipt.parse("dial", claimed))
        assertEquals(Status.UNCONFIRMED, PhoneLaunchReceipt.verdict("dial", claimed).status)
        assertEquals(Status.FAILED, PhoneLaunchReceipt.verdict("dial", JSONObject().put("error", "no app")).status)
        assertNull(PhoneLaunchReceipt.parse("set_timer", JSONObject(PhoneLaunchReceipt.create("timer 0s", true))))
    }
}
