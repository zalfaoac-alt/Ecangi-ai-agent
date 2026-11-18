package org.ecangi.agent.hybrid

import org.junit.Assert.*
import org.junit.Test

class HybridPolicyTest {
    @Test fun autoUsesCloudOnlyWithValidatedConnectivityAndCredential() {
        assertEquals(HybridEngine.CLOUD, HybridPolicy.select(
            HybridMode.AUTO, online = true, keyPresent = true, modelPresent = false))
    }

    @Test fun autoFallsBackOfflineWhenNetworkLost() {
        assertEquals(HybridEngine.LOCAL, HybridPolicy.select(
            HybridMode.AUTO, online = false, keyPresent = true, modelPresent = true))
        assertEquals(HybridEngine.LOCAL, HybridPolicy.select(
            HybridMode.AUTO, online = true, keyPresent = false, modelPresent = true))
    }

    @Test fun onlineNeverUsesLocalSilently() {
        assertThrows(IllegalStateException::class.java) {
            HybridPolicy.select(HybridMode.ONLINE, false, true, true)
        }
        assertThrows(IllegalStateException::class.java) {
            HybridPolicy.select(HybridMode.ONLINE, true, false, true)
        }
        assertEquals(HybridEngine.CLOUD, HybridPolicy.select(
            HybridMode.ONLINE, true, true, true))
    }

    @Test fun offlineIsIsolatedRegardlessOfInternetAndCloudKey() {
        assertEquals(HybridEngine.LOCAL, HybridPolicy.select(
            HybridMode.OFFLINE, true, true, true))
        assertThrows(IllegalStateException::class.java) {
            HybridPolicy.select(HybridMode.OFFLINE, true, true, false)
        }
    }

    @Test fun endpointDisallowsNonPublicAndNonHttpsDestinations() {
        assertTrue(HybridSettings.validEndpoint("https://api.openai.com/v1"))
        assertTrue(HybridSettings.validEndpoint("https://proxy.example.org/api/v1"))
        assertFalse(HybridSettings.validEndpoint("http://proxy.example.org/v1"))
        assertFalse(HybridSettings.validEndpoint("https://127.0.0.1/v1"))
        assertFalse(HybridSettings.validEndpoint("https://user:pass@proxy.example.org/v1"))
        assertFalse(HybridSettings.validEndpoint("https://proxy.example.org/../../secrets"))
        assertFalse(HybridSettings.validEndpoint("https://proxy.example.org/v1?key=value"))
        assertFalse(HybridSettings.validEndpoint("https://proxy.example.org:8443/v1"))
    }

    @Test fun modelIdentifiersAreBoundedAndNotExecutableUrls() {
        assertTrue(HybridSettings.validModel("gemini-2.5-flash"))
        assertTrue(HybridSettings.validModel("gpt-4.1-mini"))
        assertFalse(HybridSettings.validModel("not a model"))
        assertFalse(HybridSettings.validModel(""))
        assertFalse(HybridSettings.validModel("model?api_key=x"))
    }
}
