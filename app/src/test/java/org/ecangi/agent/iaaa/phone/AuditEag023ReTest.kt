package org.ecangi.agent.iaaa.phone

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Auditor re-test, EAG-023: the alarm arguments a model may use must come from the owner's own words. */
class AuditEag023ReTest {
    private val order = PhoneIntents.Owner(text = "حط منبه الساعة 7 الصبح", earlier = "")

    @Test fun aCorrectionAcceptsTheCorrectedTimeOnly() {
        val owner = PhoneIntents.Owner(text = "خليها 7:30", earlier = "حط منبه الساعة 7 الصبح")
        assertTrue(PhoneIntents.alarmArgumentsAllowed(owner, "07:30", null))
        assertFalse(PhoneIntents.alarmArgumentsAllowed(owner, "08:00", null))
        assertFalse(PhoneIntents.alarmArgumentsAllowed(owner, "07:30", "gym"))
    }

    @Test fun aDirectOrderAcceptsOnlyTheTimeHeAskedFor() {
        assertTrue(PhoneIntents.alarmArgumentsAllowed(order, "07:00", null))
        assertFalse("model changed the time he asked for", PhoneIntents.alarmArgumentsAllowed(order, "09:00", null))
    }

    @Test fun aBareYesAfterAnOrderAcceptsOnlyTheRequestedTime() {
        val yes = PhoneIntents.Owner(text = "نعم", earlier = "حط منبه الساعة 7 الصبح")
        assertTrue(PhoneIntents.alarmArgumentsAllowed(yes, "07:00", null))
        assertFalse("yes must not authorize a different time", PhoneIntents.alarmArgumentsAllowed(yes, "09:00", null))
    }

    @Test fun aCorrectionAfterAnUnrelatedTurnIsRefused() {
        val owner = PhoneIntents.Owner(text = "خليها 7:30", earlier = "شو الطقس اليوم")
        assertFalse(PhoneIntents.alarmArgumentsAllowed(owner, "07:30", null))
    }

    @Test fun aBareYesAfterAnUnrelatedTurnIsRefused() {
        val owner = PhoneIntents.Owner(text = "نعم", earlier = "شو الطقس اليوم")
        assertFalse(PhoneIntents.alarmArgumentsAllowed(owner, "07:00", null))
    }

    @Test fun aLabelHeDidNotAskForIsRefused() {
        assertFalse(PhoneIntents.alarmArgumentsAllowed(order, "07:00", "اجتماع"))
    }
}
