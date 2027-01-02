package org.ecangi.agent.iaaa.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

class ServiceCredentialCheckTest {
    private val fake = "synthetic-not-a-real-key"
    @Test fun metadataOnlyAndNoUnverifiedExaProbe() {
        for (p in listOf("deepseek", "gemini", "tavily", "composio")) {
            val r = ServiceCredentialCheck.request(p, fake)!!
            assertEquals("GET", r.method)
            assertNull(r.body)
            assertTrue(r.url.isHttps)
            assertFalse(r.url.toString().contains(fake))
            assertEquals(1, r.headers.values(if (p == "gemini") "x-goog-api-key" else
                if (p == "composio") "x-api-key" else "Authorization").size)
        }
        assertNull(ServiceCredentialCheck.request("exa", fake))
        assertNull(ServiceCredentialCheck.request("unknown", fake))
        assertNull(ServiceCredentialCheck.request("deepseek", ""))
    }
    @Test fun typedMetadataAndFailureClasses() {
        fun status(p: String, code: Int, body: String) = ServiceCredentialCheck.classify(p, code, body)
        assertEquals(ServiceCredentialCheck.Status.AUTHORIZED, status("deepseek", 200, """{"is_available":true,"balance_infos":[]}"""))
        assertEquals(ServiceCredentialCheck.Status.UNVERIFIED, status("deepseek", 200, """{"is_available":true}"""))
        assertEquals(ServiceCredentialCheck.Status.NO_BALANCE, status("deepseek", 200, """{"is_available":false,"balance_infos":[]}"""))
        assertEquals(ServiceCredentialCheck.Status.AUTHORIZED, status("gemini", 200, """{"models":[]}"""))
        assertEquals(ServiceCredentialCheck.Status.AUTHORIZED, status("tavily", 200, """{"key":{},"account":{}}"""))
        assertEquals(ServiceCredentialCheck.Status.AUTHORIZED, status("composio", 200, """{"items":[]}"""))
        assertEquals(ServiceCredentialCheck.Status.REFUSED, status("tavily", 401, ""))
        assertEquals(ServiceCredentialCheck.Status.REFUSED, status("gemini", 400, """{"error":{"details":[{"reason":"API_KEY_INVALID"}]}}"""))
        assertEquals(ServiceCredentialCheck.Status.LIMITED, status("deepseek", 429, ""))
        assertEquals(ServiceCredentialCheck.Status.SERVICE_ERROR, status("exa", 503, ""))
        for (body in listOf("", "{}", """{"is_available":"true","balance_infos":[]}""", """{"is_available":true,"balance_infos":[]} trailing"""))
            assertEquals(ServiceCredentialCheck.Status.UNVERIFIED, status("deepseek", 200, body))
        assertEquals(ServiceCredentialCheck.Status.UNVERIFIED, status("deepseek", 302, ""))
    }
    @Test fun evidenceIsNotPerpetualAndCannotCarrySecrets() {
        val proof = ServiceCredentialCheck.Evidence(ServiceCredentialCheck.Status.AUTHORIZED, 1000,
            ServiceCredentialCheck.Basis.METADATA)
        assertEquals(proof, ServiceCredentialCheck.Evidence.decode(proof.encode()))
        assertFalse(proof.encode().contains(fake))
        assertEquals(ServiceCredentialCheck.Status.AUTHORIZED, proof.atTime(1000))
        assertEquals(ServiceCredentialCheck.Status.UNVERIFIED, proof.atTime(999))
        assertEquals(ServiceCredentialCheck.Status.UNVERIFIED, proof.atTime(1000 + ServiceCredentialCheck.MAX_AGE))
        assertNull(ServiceCredentialCheck.Evidence.decode("""{"status":"made-up","at":1000}"""))
    }

    @Test fun actualMetadataBoundaryUsesOnlyAnInjectedSyntheticResponse() = kotlinx.coroutines.runBlocking {
        var attempts = 0
        val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            attempts++
            val request = chain.request()
            assertEquals("api.deepseek.com", request.url.host)
            assertEquals("GET", request.method)
            assertEquals("Bearer $fake", request.header("Authorization"))
            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(302).message("synthetic redirect").header("Location", "https://untrusted.invalid/")
                .body("".toResponseBody(null)).build()
        }.build()
        assertEquals(ServiceCredentialCheck.Status.UNVERIFIED, ServiceCredentialCheck.check("deepseek", fake, client)
            .status)
        assertEquals(1, attempts)
        assertEquals(ServiceCredentialCheck.Status.UNVERIFIED, ServiceCredentialCheck.check("exa", fake, client).status)
        assertEquals(1, attempts)
        assertNull(ServiceCredentialCheck.providerFor("api.deepseek.com.attacker.invalid"))
    }
}
