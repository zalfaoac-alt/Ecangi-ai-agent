package org.ecangi.agent.iaaa.radar

import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarNotificationTest {
    @Test fun postedDoesNotClaimObservedDelivery() {
        val state = RadarState(delivery = AlertDelivery.POSTED)
        assertTrue(speaking("fr") { deliveryLabel(state, false) }.contains("réception non vérifiée"))
        assertTrue(speaking("en") { deliveryLabel(state, false) }.contains("its arrival is not proved"))
        assertTrue(deliveryLabel(state, true).contains("وصوله غير مثبت"))
    }

    @Test fun runtimeDenialOrDisabledChannelNeverBecomesPosted() {
        assertFalse(RadarNotification.allowed(34, false, true, true))
        assertFalse(RadarNotification.allowed(35, true, false, true))
        assertFalse(RadarNotification.allowed(35, true, true, false))
        assertTrue(RadarNotification.allowed(35, true, true, true))
        assertTrue(RadarNotification.allowed(32, false, true, true))
    }
}
