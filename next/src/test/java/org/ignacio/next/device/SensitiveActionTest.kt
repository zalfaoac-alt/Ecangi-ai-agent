package org.ignacio.next.device

import org.junit.Assert.*
import org.junit.Test

class SensitiveActionTest {
    @Test fun sensitiveButtonsRequireUserConfirmation() {
        assertTrue(SensitiveAction.needsConfirmation("tap", "Send",
            "com.google.android.gm"))
        assertTrue(SensitiveAction.needsConfirmation("tap", "احذف",
            "com.google.android.apps.photos"))
        assertTrue(SensitiveAction.needsConfirmation("tap", "Pay",
            "com.example.store"))
        assertTrue(SensitiveAction.needsConfirmation("tap", "Continue",
            "com.example.bank"))
        assertTrue(SensitiveAction.needsConfirmation("type", "Private data",
            "com.example.notes"))
    }
    @Test fun ordinaryNavigationDoesNotCreateFakeApprovals() {
        assertFalse(SensitiveAction.needsConfirmation("tap", "Next page",
            "com.example.reader"))
    }
}
