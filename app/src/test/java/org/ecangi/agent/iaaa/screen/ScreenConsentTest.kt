package org.ecangi.agent.iaaa.screen

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenConsentTest {
    private val act = ScreenAct(ScreenAct.Kind.TAP, "com.mybank.app", "Pay now", money = true)
    private val button = ScreenElement(1, "Next", "Button", 0, 0, 10, 10, true, false, false)
    private fun code(s: String?) = s?.let { JSONObject(it).getJSONObject("error").getString("code") }
    private fun answered(said: Boolean?) = runBlocking {
        withContext(PhoneIntents.Owner("pay the bill")) { code(ScreenConsent.refusal(act) { said }) }
    }

    @Test fun onlyAClearYesAllowsTheAct() {
        assertNull(answered(true))
        assertEquals("DENIED_BY_OWNER", answered(false))
        assertEquals("NEEDS_OWNER", answered(null))
    }

    @Test fun nobodyIsAskedAndNothingIsDoneWhenHeIsAway() = runBlocking {
        val never = ScreenConsent.Asker { error("must not ask") }
        assertEquals("NEEDS_OWNER", code(ScreenConsent.refusal(act, never)))
        withContext(PhoneIntents.Owner("x") + PhoneIntents.Unattended) {
            assertEquals("NEEDS_OWNER", code(ScreenConsent.refusal(act, never)))
        }
    }

    @Test fun insideAMoneyAppEveryPressIsAskedEvenWhenItsNameSaysNothing() {
        val permit = ScreenPermit.take(ScreenRun())
        assertFalse(permit.asksFirst(button, "com.android.settings"))
        permit.enter("lb.plain.name")
        assertTrue("an app he was asked about by its label", permit.asksFirst(button, "lb.plain.name"))
        assertFalse(permit.mayTouch(button, "lb.plain.name"))
        permit.approve(button)
        assertTrue(permit.mayTouch(button, "lb.plain.name"))
        assertFalse("a yes never opens another money app", permit.mayTouch(button, "com.mybank.app"))
    }

    @Test fun aYesNeverLiftsTheBanOnErasing() {
        val erase = button.copy(text = "Erase all data")
        val permit = ScreenPermit.take(ScreenRun()).apply { approve(erase) }
        assertFalse(permit.mayTouch(erase, "com.android.settings"))
    }

    @Test fun oneRequestsYesIsNotAnothers() {
        ScreenPermit.take(ScreenRun()).enter("com.mybank.app")
        assertFalse(ScreenPermit.take(ScreenRun()).mayWorkIn("com.mybank.app"))
        assertFalse(ScreenPermit.take().apply { enter("com.mybank.app") }.mayWorkIn("com.mybank.app"))
    }

    @Test fun passwordsAndCardNumbersAreNeverTypedAndAmountsAre() {
        for (text in listOf("4111 1111 1111 1111", "password: Hunter2secret"))
            assertNotNull(text, ScreenConsent.privateText(text))
        for (text in listOf("250", "إيجار شهر كانون الثاني", "Maya")) assertNull(text, ScreenConsent.privateText(text))
    }

    @Test fun cardNumbersShownByAMoneyAppAreHiddenAndTheBalanceIsNot() {
        assertFalse("1111 1111" in SecretFilter.mask("Card 4111 1111 1111 1111"))
        assertEquals("Balance 1,250.75 USD", SecretFilter.mask("Balance 1,250.75 USD"))
    }
}
