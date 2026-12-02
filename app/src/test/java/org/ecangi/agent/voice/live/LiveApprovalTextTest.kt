package org.ecangi.agent.voice.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveApprovalTextTest {
    private fun request(message: String) = LiveApprovalQueue.Request(1, "فتح التطبيق", message, "موافقة")

    @Test fun shortMessageIsShownWhole() {
        assertEquals("افتح تطبيق الصور", LiveApprovalText.body(request("  افتح تطبيق الصور  ")))
    }

    @Test fun longMessageIsCappedWithEllipsis() {
        val body = LiveApprovalText.body(request("أ".repeat(2000)))
        assertEquals(LiveApprovalText.MAX_BODY_CHARS, body.length)
        assertTrue(body.endsWith("…"))
    }

    @Test fun titleIsPrefixedAndCapped() {
        assertEquals("طلب موافقة: فتح التطبيق", LiveApprovalText.title(request("x")))
        assertTrue(LiveApprovalText.title(LiveApprovalQueue.Request(1, "ب".repeat(300), "x", "y")).length <= 120)
    }
}
