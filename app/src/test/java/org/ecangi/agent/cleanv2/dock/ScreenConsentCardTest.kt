package org.ecangi.agent.cleanv2.dock

import org.ecangi.agent.iaaa.screen.ScreenAct
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenConsentCardTest {
    @Test fun heSeesTheVeryButtonTheAppAndTheWholeText() {
        val tap = ScreenConsentText.question(ScreenAct(ScreenAct.Kind.TAP, "p", "Pay 250 USD", true), "My Bank")
        assertTrue(tap, "Pay 250 USD" in tap && "My Bank" in tap)
        val text = "long ".repeat(300)
        assertTrue(text in ScreenConsentText.question(ScreenAct(ScreenAct.Kind.TYPE, "p", text, true), "My Bank"))
    }

    @Test fun aButtonWithoutANameIsSaidToHaveNone() = assertNotEquals(
        ScreenConsentText.question(ScreenAct(ScreenAct.Kind.TAP, "p", "x"), "A"),
        ScreenConsentText.question(ScreenAct(ScreenAct.Kind.TAP, "p"), "A"))

    @Test fun moneyAndSendingAreWarnedOfDifferently() = assertNotEquals(
        ScreenConsentText.warning(ScreenAct(ScreenAct.Kind.TAP, "p", "x", true)),
        ScreenConsentText.warning(ScreenAct(ScreenAct.Kind.TAP, "p", "x")))
}
