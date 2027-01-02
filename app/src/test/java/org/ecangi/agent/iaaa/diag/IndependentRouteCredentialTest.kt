package org.ecangi.agent.iaaa.diag

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.deepmemory.FakePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.nio.file.Files

class IndependentRouteCredentialTest {
    @Test fun httpSuccessIsNotAuthenticationUnlessActualSearchBodyIsVerified() {
        val app = FakePhone(Files.createTempDirectory("credential-route").toFile())
        val prefs = FakePreferences()
        val oldNote = ServiceWatch.note; val oldOnline = ServiceWatch.online
        // Restore the exact process-global binding after invoking the actual install/interceptor path.
        val field = ServiceWatch::class.java.getDeclaredField("credentialStart").apply { isAccessible = true }
        val oldBinding = field.get(null)
        GroqKeyStore.testStorage = { prefs }
        val oldKeyOverride = DeviceKey.override
        DeviceKey.resetForTests()
        DeviceKey.override = { javax.crypto.spec.SecretKeySpec(ByteArray(32) { 17 }, "AES") }
        try {
            val store = GroqKeyStore(app, "exa"); store.save("synthetic-audit-key")
            ServiceWatch.install(app)
            var body = """{"success":false,"error":{"code":"AUTH"}}"""
            var wires = 0; var status = 200
            val client = OkHttpClient.Builder().addInterceptor(ServiceWatch.on(Service.Kind.EXA))
                .addInterceptor { chain ->
                    wires++
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status)
                        .message("synthetic").body(body.toResponseBody()).build()
                }.build()
            val request = Request.Builder().url("https://api.exa.ai/search")
                .header("x-api-key", "synthetic-audit-key").build()
            client.newCall(request).execute().use { assertEquals(body, it.body!!.string()) }
            assertNotEquals("A bare HTTP success does not prove authentication",
                ServiceCredentialCheck.Status.AUTHORIZED,
                store.validation()?.atTime(System.currentTimeMillis()))
            body = """{"results":[]}"""
            client.newCall(request).execute().use { assertEquals(body, it.body!!.string()) }
            assertEquals(ServiceCredentialCheck.Status.AUTHORIZED, store.validation()
                ?.atTime(System.currentTimeMillis()))
            assertEquals(ServiceCredentialCheck.Basis.STRUCTURED_RESPONSE, store.validation()?.basis)
            assertEquals(2, wires) // non-network terminal fake only
            status = 401
            client.newCall(request).execute().close()
            assertEquals("A refused key is not a good key", ServiceCredentialCheck.Status.REFUSED,
                store.validation()?.atTime(System.currentTimeMillis()))
        } finally {
            GroqKeyStore.testStorage = null
            field.set(null, oldBinding)
            ServiceWatch.note = oldNote
            ServiceWatch.online = oldOnline
            DeviceKey.resetForTests()
            DeviceKey.override = oldKeyOverride
        }
        assertFalse("The synthetic handset must not leave a device initialized for later JVM tests", DeviceKey.onPhone)
    }
}
