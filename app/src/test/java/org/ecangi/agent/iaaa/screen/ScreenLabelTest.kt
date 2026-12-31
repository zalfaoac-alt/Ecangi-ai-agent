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
            assertTrue(inside, ScreenPolicy.isSensitive(ScreenLabel.of("Cart", "row", listOf("1", "2", "3", "4", "5", "6", inside))))
        }
        assertTrue("its hidden name says it", ScreenPolicy.isSensitive(ScreenLabel.of("", "delete", listOf("OK"))))
        assertFalse(ScreenPolicy.isSensitive(ScreenLabel.of("Cart", "row", listOf("Two items"))))
    }
}
