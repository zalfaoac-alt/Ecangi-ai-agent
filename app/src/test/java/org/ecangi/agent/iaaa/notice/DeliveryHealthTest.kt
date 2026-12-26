package org.ecangi.agent.iaaa.notice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeliveryHealthTest {
    private fun fixes(facts: DeliveryHealth.Facts) = DeliveryHealth.limits(facts).map { it.fix }

    @Test fun aPhoneWithNothingInTheWayShowsNoWarning() {
        assertTrue(DeliveryHealth.limits(DeliveryHealth.Facts()).isEmpty())
    }

    @Test fun everythingInTheWayIsSaidTheGravestFirst() {
        val facts = DeliveryHealth.Facts(closed = listOf(NoticeKind.REMINDER), silenced = true, exact = false,
            batterySaved = true, restricted = true)
        assertEquals(listOf(DeliveryHealth.Fix.CHANNEL, DeliveryHealth.Fix.APP, DeliveryHealth.Fix.ALARMS,
            DeliveryHealth.Fix.SILENCE, DeliveryHealth.Fix.BATTERY), fixes(facts))
        assertEquals("eagle_reminders", DeliveryHealth.limits(facts).first().channel)
    }

    @Test fun withEverythingOffOneLineSaysItInsteadOfOneForEachKind() {
        assertEquals(listOf(DeliveryHealth.Fix.NOTIFICATIONS),
            fixes(DeliveryHealth.Facts(allowed = false, closed = NoticeKind.entries)))
    }

    @Test fun theLimitsOfAndroidAreAlwaysStated() {
        assertEquals(4, DeliveryHealth.always().toSet().size)
    }
}
