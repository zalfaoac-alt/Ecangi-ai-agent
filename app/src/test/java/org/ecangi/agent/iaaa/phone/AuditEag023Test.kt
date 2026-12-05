package org.ecangi.agent.iaaa.phone

import org.junit.Assert.assertTrue
import org.junit.Test

/** Auditor probe, EAG-023: the owner's own short Arabic time correction must still work after an alarm order. */
class AuditEag023Test {
    @Test fun anArabicTimeCorrectionAfterAnAlarmOrderStillAuthorizesTheAlarm() {
        val owner = PhoneIntents.Owner(text = "خليها 7:30", earlier = "ضع منبه الساعة 7 الصبح")
        assertTrue(PhoneIntents.ownerAsked("set_alarm", owner))
    }

    @Test fun anEnglishTimeCorrectionStillWorks() {
        val owner = PhoneIntents.Owner(text = "make it 7:30", earlier = "set an alarm for 7 am")
        assertTrue(PhoneIntents.ownerAsked("set_alarm", owner))
    }
}
