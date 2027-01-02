package org.ecangi.agent.iaaa.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenLabelTest {
    @Test fun aButtonWithoutWordsIsCalledByTheWordsInsideIt() {
        assertEquals("Continue", ScreenLabel.of("", "", listOf("Continue")))
        assertEquals("Next", ScreenLabel.of("Next", "button_1", listOf("Step 2")))
        assertEquals("button_1", ScreenLabel.of("", "button_1"))
        assertEquals("", ScreenLabel.of("", ""))
    }

    @Test fun aSensitiveWordInsideAButtonIsNeverLeftOut() {
        for (inside in listOf("Pay now", "ادفع الآن", "Delete", "إرسال")) {
            assertTrue(inside, ScreenPolicy.isSensitive(ScreenLabel.of("", "", listOf(inside))))
            assertTrue(inside, ScreenPolicy.isSensitive(ScreenLabel.of("Cart", "row", listOf("1", "2", "3", "4", "5",
                "6", inside))))
        }
        for (id in listOf("btn_pay", "pay_button", "buttonPay", "btn_send", "icDelete2", "PayNow", "send-1"))
            assertTrue(id, ScreenPolicy.isSensitive(ScreenLabel.of("", id)))
        assertFalse(ScreenPolicy.isSensitive(ScreenLabel.of("", "btn_payload")))
        assertFalse("its words say what it is", ScreenPolicy.isSensitive(ScreenLabel.of("Photo", "post_item")))
        for (words in listOf("Continue", "OK", "التالي")) for (id in listOf("btn_pay", "buttonPay", "send_button"))
            assertTrue("$words $id", ScreenPolicy.isSensitive(ScreenLabel.of(words, id)))
        assertFalse(ScreenPolicy.isSensitive(ScreenLabel.of("Continue", "btn_next")))
        assertTrue(ScreenPolicy.isSensitive(ScreenLabel.of("Row", "", listOf("Clear", "data"))))
        assertTrue("its hidden name says it", ScreenPolicy.isSensitive(ScreenLabel.of("", "delete", listOf("OK"))))
        assertFalse(ScreenPolicy.isSensitive(ScreenLabel.of("Cart", "row", listOf("Two items"))))
    }
}
