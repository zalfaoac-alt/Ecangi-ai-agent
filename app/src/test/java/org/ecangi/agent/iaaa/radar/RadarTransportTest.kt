package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import okio.Buffer

class RadarTransportTest {
    @Test fun preparedRequestCannotRedirectPrivateProfileToAnArbitraryHost() {
        val transport = RadarTransport()
        val config = RadarConfig("Lebanon", "registered&other=secret", false, false, true)
        val request = requireNotNull(transport.request(config))
        assertEquals("api.reliefweb.int", request.url.host)
        assertEquals("/v2/jobs", request.url.encodedPath)
        assertEquals("registered&other=secret", request.url.queryParameter("appname"))
        assertEquals(setOf("appname"), request.url.queryParameterNames)
        assertEquals("POST", request.method)
        val buffer = Buffer()
        request.body!!.writeTo(buffer)
        assertFalse(buffer.readUtf8().contains(config.appName))
        assertNull(transport.request(config.copy(approved = false)))
    }
}
