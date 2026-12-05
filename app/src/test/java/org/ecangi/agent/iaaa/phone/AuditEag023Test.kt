package org.ecangi.agent.iaaa.phone

import org.junit.Assert.assertTrue
import org.junit.Test

/** Auditor probe, EAG-023: the owner's own alarm order and his short Arabic correction must both authorize. */
class AuditEag023Test {
    @Test fun anArabicCorrectionAfterAnAlarmOrderAuthorizesTheAlarm() {
        val owner = PhoneIntents.Owner(text = "خليها 7:30", earlier = "حط منبه الساعة 7 الصبح")
        assertTrue(PhoneIntents.ownerAsked("set_alarm", owner))
    }

    @Test fun anEnglishCorrectionAfterAnAlarmOrderStillWorks() {
        val owner = PhoneIntents.Owner(text = "make it 7:30", earlier = "set an alarm for 7 am")
        assertTrue(PhoneIntents.ownerAsked("set_alarm", owner))
    }

    @Test fun anAlarmOrderInTheLebaneseFormAuthorizesTheAlarm() {
        val owner = PhoneIntents.Owner(text = "حط منبه الساعة 7 الصبح", earlier = "")
        assertTrue(PhoneIntents.ownerAsked("set_alarm", owner))
    }
}
