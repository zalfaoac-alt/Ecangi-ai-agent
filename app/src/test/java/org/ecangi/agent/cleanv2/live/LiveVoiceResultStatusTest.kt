package org.ecangi.agent.cleanv2.live

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveVoiceResultStatusTest {
    @Test fun noReceiptOrOnlyDispatchCannotBeSpokenAsVerified() {
        assertEquals(LiveVoiceResultStatus.NO_RECEIPT, LiveVoiceResultStatus.from(emptyList()))
        assertEquals(LiveVoiceResultStatus.UNCONFIRMED, LiveVoiceResultStatus.from(listOf("EXECUTED")))
        assertEquals(LiveVoiceResultStatus.UNCONFIRMED, LiveVoiceResultStatus.from(listOf("UNCONFIRMED")))
    }

    @Test fun verifiedEffectDoesNotMaskFailureOrLackOfProofOfAnotherEffect() {
        assertEquals(LiveVoiceResultStatus.VERIFIED, LiveVoiceResultStatus.from(listOf("VERIFIED")))
        assertEquals(LiveVoiceResultStatus.INCOMPLETE, LiveVoiceResultStatus.from(listOf("VERIFIED", "FAILED")))
        assertEquals(LiveVoiceResultStatus.INCOMPLETE, LiveVoiceResultStatus.from(listOf("VERIFIED", "PARTIAL")))
        assertEquals(LiveVoiceResultStatus.UNCONFIRMED, LiveVoiceResultStatus.from(listOf("VERIFIED", "EXECUTED")))
        assertEquals(LiveVoiceResultStatus.UNCONFIRMED, LiveVoiceResultStatus.from(listOf("UNRECOGNIZED")))
    }
}
