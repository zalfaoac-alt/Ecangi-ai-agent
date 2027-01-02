package org.ecangi.agent.iaaa.predictive

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.predictive.PredictiveFixture.Companion.signal
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Known pre-dispatch denial is not an ambiguous crash; the same card must remain eligible. */
class PredictiveDeliveryWitnessTest {
    @get:Rule val dir = TemporaryFolder()
    @After fun resume() = ScreenPolicy.resume(byOwner = true)
    @Test fun aKnownRejectedNotificationRemainsEligibleWhenTheChannelRecovers() = runBlocking {
        val f = PredictiveFixture(dir.root)
        f.consent(daily = true)
        val row = signal("synthetic")
        f.evidence.promises = { listOf(row) }
        f.device.rejectAlertBeforeDispatch = true
        f.runtime.notify(f.registry, requireNotNull(f.scan(background = true)))
        assertEquals(1, f.device.alertAttempts)
        assertFalse("alert" in f.device.log)
        f.device.rejectAlertBeforeDispatch = false
        f.runtime.notify(f.registry, requireNotNull(f.scan(background = true)))
        assertEquals("Known undelivered alert must not be swallowed by reservation", 2, f.device.alertAttempts)
        assertEquals(1, f.device.log.count { it == "alert" })
        f.runtime.notify(f.registry, requireNotNull(f.scan(background = true)))
        assertEquals("Successful alert must not duplicate", 2, f.device.alertAttempts)
    }

    @Test fun aLostReceiptAfterPossibleDeliveryMustNotPostTwice() = runBlocking {
        val f = PredictiveFixture(dir.root)
        f.consent(daily = true)
        val row = signal("synthetic uncertain")
        f.evidence.promises = { listOf(row) }
        f.device.loseAlertReceipt = true
        assertTrue(runCatching { f.runtime.notify(f.registry, requireNotNull(f.scan(background = true))) }.isFailure)
        assertEquals(1, f.device.log.count { it == "alert" })
        f.device.loseAlertReceipt = false
        f.runtime.notify(f.registry, requireNotNull(f.scan(background = true)))
        assertEquals("Unknown delivery remains reserved", 1, f.device.alertAttempts)
    }
}
