package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicProviderSectionTest {
    @Test fun draftCredentialNeverMovesFromOriginalEndpoint() {
        assertEquals("key", dynamicDraftKey("key", "https://first.invalid/v1", "https://first.invalid/v1/"))
        assertEquals("", dynamicDraftKey("key", "https://first.invalid/v1", "https://second.invalid/v1"))
        assertEquals("", dynamicDraftKey("key", "https://first.invalid/v1", "https://first.invalid/v2"))
        assertEquals("", dynamicDraftKey("key", "https://first.invalid/v1", "http://first.invalid/v1"))
    }

    @Test fun discoveryDoesNotUseUnknownProviderWithoutSpecificAuthorization() {
        assertFalse(dynamicCanDiscover("https://unknown.invalid/v1", "test", false, false))
        assertTrue(dynamicCanDiscover("https://unknown.invalid/v1", "test", true, false))
        assertFalse(dynamicCanDiscover("https://unknown.invalid/v1", "test", true, true))
        assertFalse(dynamicCanDiscover("http://unknown.invalid/v1", "test", true, false))
        assertFalse(dynamicCanDiscover("https://unknown.invalid/v1", "", true, false))
    }
}
