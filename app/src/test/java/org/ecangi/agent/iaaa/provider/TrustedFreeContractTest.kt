package org.ecangi.agent.iaaa.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

class TrustedFreeContractTest {
    private fun model(url: String = "https://openrouter.ai/api/v1", id: String = "vendor/new-model") =
        BackupModel.of("New model", url, id, "0", "0")!!
    @Test fun onlyExactOfficialProtocolAndExactZeroCatalogEntryQualify() {
        val raw = """{"data":[{"id":"vendor/new-model","pricing":""" +
            """{"prompt":"0","completion":"0","request":"0","image":"0"}}]}"""
        assertTrue(TrustedFreeContract.catalogZero(model(), raw))
        assertFalse(TrustedFreeContract.catalogZero(model("https://untrusted.invalid/v1"), raw))
        assertFalse(TrustedFreeContract.catalogZero(model(id = "vendor/other-model"), raw))
        val duplicate = JSONObject(raw).apply { getJSONArray("data").put(getJSONArray("data").getJSONObject(0)) }
        assertFalse(TrustedFreeContract.catalogZero(model(), duplicate.toString()))
        assertFalse(TrustedFreeContract.catalogZero(model(), raw.replace("\"image\":\"0\"", "\"image\":\"1\"")))
        assertFalse(TrustedFreeContract.catalogZero(model(), raw.replace("\"prompt\":\"0\",", "")))
        assertFalse(TrustedFreeContract.catalogZero(model(), raw.replace("\"request\":\"0\"",
            "\"request\":\"0\",\"reasoning\":\"1\"")))
    }
    @Test fun zeroKeyLimitMustIncludeExternalBillingAndBeAnInferenceKey() {
        val raw = """{"data":{"limit":0,"limit_remaining":0,"include_byok_in_limit":true,"is_management_key":false}}"""
        assertTrue(TrustedFreeContract.zeroKeyLimit(raw))
        assertFalse(TrustedFreeContract.zeroKeyLimit(raw.replace("true","false")))
        assertFalse(TrustedFreeContract.zeroKeyLimit(raw.replace("\"limit\":0", "\"limit\":1")))
        assertFalse(TrustedFreeContract.zeroKeyLimit(raw.replace("\"limit_remaining\":0", "\"limit_remaining\":null")))
        assertFalse(TrustedFreeContract.zeroKeyLimit(raw.replace("\"is_management_key\":false",
            "\"is_management_key\":true")))
    }

    @Test fun malformedOrExplicitlyFailedBillingEvidenceCannotAuthorizeFreeDispatch() {
        val catalog = """{"data":[{"id":"vendor/new-model","pricing":{"prompt":"0","completion":"0","request":"0","image":"0"}}]}"""
        val key = """{"data":{"limit":0,"limit_remaining":0,"include_byok_in_limit":true,"is_management_key":false}}"""
        for (bad in listOf(catalog.replaceFirst("{", "{\"success\":false,"),
            catalog.replaceFirst("{", "{\"error\":{},"), catalog.replace('"', '\''))) {
            assertFalse(bad, TrustedFreeContract.catalogZero(model(), bad))
        }
        for (bad in listOf(key.replaceFirst("{", "{\"success\":false,"), key.replaceFirst("{", "{\"error\":{},"),
            key.replace('"', '\''))) {
            assertFalse(bad, TrustedFreeContract.zeroKeyLimit(bad))
        }
        assertTrue(TrustedFreeContract.catalogZero(model(), catalog))
        assertTrue(TrustedFreeContract.zeroKeyLimit(key))
    }
    @Test fun unverifiedCatalogPriceNeverCreatesFreeEligibility() {
        val r = DynamicProviderRegistry(object: DynamicProviderRegistry.Records {
            var data = ""
            override fun read() = data
            override fun write(value: String) { data = value }
        })
        val draft = r.add(model(), "test-secret", false)
        assertTrue(draft.canVerifyFree)
        assertFalse(draft.canExamine)
        assertFalse(draft.eligible)
        assertNull(r.qualify(draft, ModelExam.Result.PASSED, true))
    }

    @Test fun newCatalogModelRequiresFreshEvidenceBeforeEveryInferenceAndEditRevokesProof() = runBlocking {
        val r = DynamicProviderRegistry(object: DynamicProviderRegistry.Records {
            var data = ""
            override fun read() = data
            override fun write(value: String) { data = value }
        })
        val catalog = """{"data":[{"id":"vendor/new-model","pricing":""" +
            """{"prompt":"0","completion":"0","request":"0","image":"0"}}]}"""
        val key = """{"data":{"limit":0,"limit_remaining":0,"include_byok_in_limit":true,"is_management_key":false}}"""
        MockWebServer().use { server ->
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().url(server.url(chain.request().url.encodedPath)).build())
            }.build()
            val draft = r.add(model(), "test-secret", false)
            server.enqueue(MockResponse().setBody(catalog)); server.enqueue(MockResponse().setBody(key))
            val proof = TrustedFreeContract.Evidence.verify(draft.model, draft.credential, client) {}!!
            val verified = r.verifyCatalog(draft, proof)!!
            assertEquals(DynamicProviderRegistry.Billing.FREE, verified.billing)
            val qualified = r.qualify(verified, ModelExam.Result.PASSED, true)!!
            assertTrue(qualified.eligible)
            val backup = r.exportSettings()
            assertFalse(backup.toString().contains("free_catalog_proof"))
            assertFalse(backup.toString().contains("test-secret"))
            val restored = DynamicProviderRegistry.parseSettings(backup).single()
            assertFalse(restored.catalogFree)
            assertFalse(restored.eligible)
            assertFalse(restored.enabled)
            assertFalse(r.current(draft))
            val meter = object: ModelMeter {
                override fun before() = Unit
                override fun after(micros: Long?) { assertEquals(0L, micros) }
            }
            val runtime = DynamicProviderRuntime.transport(qualified, meter, client) {
                check(r.current(qualified))
            }
            server.enqueue(MockResponse().setBody(catalog)); server.enqueue(MockResponse().setBody(key))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"ok"}}],"usage":{"cost":0}}"""))
            assertEquals("ok", runtime.complete(JSONArray(), JSONArray(), "auto").content)
            repeat(4) { assertTrue(server.takeRequest().path in listOf("/api/v1/models", "/api/v1/key")) }
            val wire = JSONObject(server.takeRequest().body.readUtf8())
            assertEquals(0, wire.getJSONObject("provider").getJSONObject("max_price").getInt("prompt"))
            assertFalse(wire.getJSONArray("plugins").getJSONObject(0).getBoolean("enabled"))
            server.enqueue(MockResponse().setBody(catalog)); server.enqueue(MockResponse().setBody(key.replace("true",
                "false")))
            assertTrue(runCatching { runtime.complete(JSONArray(), JSONArray(), "auto") }.isFailure)
            assertEquals(7, server.requestCount)
            val changed = r.edit(qualified.id, model(), "other-secret", false)!!
            assertFalse(changed.canExamine)
            assertNull(r.verifyCatalog(changed, proof))
        }
    }
}
