package org.ecangi.agent.iaaa.phone

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Corrective register F-S04: a greeting or a new question never authorises an earlier phone action. */
class FollowUpTest {
    @Test fun confirmationsAndConcreteChangesRemainHintsForClarification() {
        assertTrue(PhoneIntents.followUpAllowed("yes"))
        assertTrue(PhoneIntents.followUpAllowed("نعم"))
        assertTrue(PhoneIntents.followUpAllowed("تمام"))
        assertTrue(PhoneIntents.followUpAllowed("make it 7:30"))
    }

    @Test fun genericYesDoesNotReauthoriseADeviceActionInAnySupportedLanguage() {
        for (reply in listOf("نعم", "إيه تمام", "eh tamam", "yes", "oui")) {
            assertFalse(reply, PhoneIntents.ownerAsked("set_alarm", PhoneIntents.Owner(reply, "set an alarm for 7")))
            assertFalse(reply, PhoneIntents.ownerAsked("screen_control", PhoneIntents.Owner(reply, "open Photos")))
        }
    }

    @Test fun anUnrelatedTimeOrAnUnnamedCorrectionDoesNotReauthoriseAnEarlierAction() {
        for (reply in listOf("class starts at 7:30", "make it 7:30", "7:30", "in 5 minutes", "الحصة الساعة 7:30",
            "à 7:30 demain", "l class btballesh 7:30")) {
            assertFalse(reply, PhoneIntents.ownerAsked("set_alarm", PhoneIntents.Owner(reply, "set an alarm for 7")))
            assertFalse(reply, PhoneIntents.ownerAsked("set_timer", PhoneIntents.Owner(reply, "set a timer for 6 minutes")))
        }
    }

    @Test fun aCurrentRequestCanChangeTheSameActionOrRequestAnotherOne() {
        assertTrue(PhoneIntents.ownerAsked("set_alarm", PhoneIntents.Owner("change the alarm to 7:30", "set an alarm for 7")))
        assertTrue(PhoneIntents.ownerAsked("set_alarm", PhoneIntents.Owner("خلّي المنبّه عالساعة سبعة ونص", "فيقني الساعة سبعة")))
        val newTimer = PhoneIntents.Owner("mets un minuteur de 5 minutes", "mets un réveil à 7 heures")
        assertTrue(PhoneIntents.ownerAsked("set_timer", newTimer))
        assertFalse(PhoneIntents.ownerAsked("set_alarm", newTimer))
    }

    @Test fun anOutwardActionIsNotReauthorisedByAChangedTarget() {
        assertFalse(PhoneIntents.ownerAsked("dial", PhoneIntents.Owner(text = "Karim 5", earlier = "call Ahmed")))
        assertFalse(PhoneIntents.ownerAsked("dial", PhoneIntents.Owner(text = "yes", earlier = "call Ahmed"))) // audit F-S04: goes to his approval button
    }

    @Test fun aBareNumberIsNotAChangeOfTheEarlierRequest() {
        assertFalse(PhoneIntents.followUpAllowed("what is 5 plus 3"))
        assertTrue(PhoneIntents.followUpAllowed("make it 7:30"))
    }

    @Test fun greetingsQuestionsAndRefusalsNeverFollow() {
        assertFalse(PhoneIntents.followUpAllowed("hi"))
        assertFalse(PhoneIntents.followUpAllowed("مرحبا"))
        assertFalse(PhoneIntents.followUpAllowed("شكرا"))
        assertFalse(PhoneIntents.followUpAllowed("what time is it?"))
        assertFalse(PhoneIntents.followUpAllowed("شو الوقت؟"))
        assertFalse(PhoneIntents.followUpAllowed("no"))
        assertFalse(PhoneIntents.followUpAllowed(""))
    }

    @Test fun aGreetingDoesNotCallAnEarlierRequest() {
        val owner = PhoneIntents.Owner(text = "hi", earlier = "call Ahmed")
        assertFalse(PhoneIntents.ownerAsked("dial", owner))
        assertFalse(PhoneIntents.ownerAsked("dial", PhoneIntents.Owner(text = "yes", earlier = "call Ahmed"))) // audit F-S04: goes to his approval button
    }
}
