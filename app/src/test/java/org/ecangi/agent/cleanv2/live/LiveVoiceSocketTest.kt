package org.ecangi.agent.cleanv2.live

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class LiveVoiceSocketTest {
    @Test fun defaultTransportTargetsOnlyTheV1BetaGoogleSocket() {
        val endpoint = LiveVoiceSocket.URL.toHttpUrl()
        assertTrue(endpoint.isHttps)
        assertEquals("generativelanguage.googleapis.com", endpoint.host)
        assertEquals("/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent", endpoint.encodedPath)
        assertNull(endpoint.query)
    }
}
