package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneFolderSearchDialogTest {
    @Test fun readingRequiresAnExplicitSelectionAndAQueryAndNeverStartsInParallel() {
        assertTrue(canSearchPhoneFolder(true, "وين المستند؟", false))
        assertFalse(canSearchPhoneFolder(false, "وين المستند؟", false))
        assertFalse(canSearchPhoneFolder(true, "   ", false))
        assertFalse(canSearchPhoneFolder(true, "test", true))
        assertFalse(canSearchPhoneFolder(true, "x".repeat(4097), false))
    }
}
