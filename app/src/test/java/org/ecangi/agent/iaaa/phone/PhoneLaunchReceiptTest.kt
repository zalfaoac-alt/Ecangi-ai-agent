package org.ecangi.agent.iaaa.phone

import org.junit.Assert.assertEquals
import org.junit.Test
import org.json.JSONObject
import org.ecangi.agent.iaaa.execution.StepVerifier

class PhoneLaunchReceiptTest {
    @Test fun forgedEffectOrWrongTargetNeverCountsAsVerified() {
        val raw = JSONObject(PhoneLaunchReceipt.create("WhatsApp message", true))
        assertEquals(StepVerifier.Status.EXECUTED, StepVerifier.verify("compose_message", true, raw.toString()).status)
        assertEquals(StepVerifier.Status.UNCONFIRMED, StepVerifier.verify("dial", true, raw.toString()).status)
        raw.put("effect_verified", true)
        assertEquals(StepVerifier.Status.UNCONFIRMED,
            StepVerifier.verify("compose_message", true, raw.toString()).status)
    }


    @Test fun openAppUsesTheSameObservedWindowReceiptWithoutVerifyingOtherEffects() {
        assertEquals(StepVerifier.Status.UNCONFIRMED,
            StepVerifier.verify("open_app", true, PhoneLaunchReceipt.create("app", false)).status)
        assertEquals(StepVerifier.Status.EXECUTED,
            StepVerifier.verify("open_app", true, PhoneLaunchReceipt.create("app", true)).status)
        assertEquals(StepVerifier.Status.UNCONFIRMED,
            StepVerifier.verify("open_app", true, PhoneLaunchReceipt.create("WhatsApp message", true)).status)
    }
}
