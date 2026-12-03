package org.ecangi.agent.iaaa.phone

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Corrective register F-S04: a greeting or a new question never authorises an earlier phone action. */
class FollowUpTest {
    @Test fun confirmationsAndConcreteChangesFollowTheRequest() {
        assertTrue(PhoneIntents.followUpAllowed("yes"))
        assertTrue(PhoneIntents.followUpAllowed("نعم"))
        assertTrue(PhoneIntents.followUpAllowed("تمام"))
        assertTrue(PhoneIntents.followUpAllowed("make it 7:30"))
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
