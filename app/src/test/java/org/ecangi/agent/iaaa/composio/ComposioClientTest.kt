package org.ecangi.agent.iaaa.composio

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.net.SocketTimeoutException
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ComposioClientTest {
    private class Sessions(var value: String? = null) : ComposioSessionStore {
        override fun read() = value
        override fun write(id: String?) { value = id }
    }
    private class Fake {
        val calls = mutableListOf<Request>()
        val responses = ArrayDeque<Any>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            calls += r
            when (val v = responses.removeFirst()) {
                is IOException -> throw v
                is Triple<*, *, *> -> Response.Builder().request(r).protocol(Protocol.HTTP_1_1)
                    .message("Fake HTTP").code(v.first as Int).header("Retry-After", v.third as String)
                    .body((v.second as String).toResponseBody()).build()
                else -> error("bad fixture")
            }
        }.build()
        fun reply(code: Int, body: String, retryAfter: String = "") { responses.add(Triple(code, body, retryAfter)) }
        fun body(n: Int) = JSONObject(Buffer().apply { calls[n].body?.writeTo(this) }.readUtf8())
    }
    private fun session(id: String) =
        """{"session_id":"$id","config":{"workbench":{"enable":false,"tool_execution_enabled":false,"proxy_execution_enabled":false}}}"""
    private fun client(f: Fake, s: Sessions = Sessions()) = ComposioClient({ "synthetic-fixture" }, s, f.client)
    private fun failure(code: ComposioError, block: () -> Any?) {
        val e = assertThrows(ComposioFailure::class.java) { block() }
        assertEquals(code, e.code)
        assertFalse(e.toString().contains("synthetic-fixture"))
        assertNull(e.cause)
    }
    @Test fun createsDisabledWorkbenchThenReusesSessionAcrossClients() {
        val f = Fake(); val s = Sessions()
        f.reply(201, session("trs_first"))
        f.reply(200, """{"items":[]}""")
        f.reply(200, """{"items":[]}""")
        client(f, s).toolkits(); client(f, s).toolkits()
        assertEquals("owner", f.body(0).getString("user_id"))
        assertTrue(f.body(0).getJSONObject("manage_connections").getBoolean("enable"))
        assertFalse(f.body(0).getJSONObject("workbench").getBoolean("enable"))
        assertEquals("trs_first", s.value)
        assertEquals(listOf("session", "toolkits", "toolkits"), f.calls.map { it.url.pathSegments.last() })
    }
    @Test fun safeReadRecreatesOnceWhenSessionNotFound() {
        val f = Fake(); val s = Sessions("trs_old")
        f.reply(404, "{}"); f.reply(201, session("trs_new")); f.reply(200, """{"items":[]}""")
        client(f, s).toolkits()
        assertEquals("trs_new", s.value)
        assertEquals(3, f.calls.size)
    }
    @Test fun rejectsSessionWithoutProofWorkbenchWasDisabled() {
        val f = Fake(); f.reply(201, """{"session_id":"trs_old"}""")
        failure(ComposioError.PROVIDER) { client(f).toolkits() }
        assertEquals(1, f.calls.size)
    }
    @Test fun parsesOnlySchemasAndConnectionStatusAndNeverOpensLink() {
        val f = Fake()
        f.reply(200, """{"success":true,"tool_schemas":{"DOC_READ":{"toolkit":"docs","tool_slug":"DOC_READ","description":"Read","input_schema":{"type":"object"}}},"toolkit_connection_statuses":[{"toolkit":"docs","has_active_connection":true}]}""")
        f.reply(201, """{"redirect_url":"https://connect.example.test/start","link_token":"not-for-model"}""")
        val c = client(f, Sessions("trs_old"))
        val hit = c.search("read a document").single()
        assertEquals("DOC_READ", hit.slug)
        assertEquals("docs", hit.toolkit)
        assertTrue(hit.connected)
        assertEquals("object", hit.schema.getString("type"))
        assertEquals("read a document", f.body(0).getJSONArray("queries").getJSONObject(0).getString("use_case"))
        assertEquals("https://connect.example.test/start", c.link("docs"))
        assertEquals(2, f.calls.size)
    }
    @Test fun executeParsesCompletionAndNeverReplaysFailures() {
        val f = Fake(); val c = client(f, Sessions("trs_current"))
        f.reply(200, """{"result_type":"completed","data":{"id":"r1"},"error":null}""")
        assertEquals("r1", c.execute("DOC_READ", JSONObject()).data?.getString("id"))
        assertEquals("DOC_READ", f.body(0).getString("tool_slug"))
        f.reply(200, """{"result_type":"completed","data":{},"error":"synthetic-fixture"}""")
        failure(ComposioError.PROVIDER) { c.execute("DOC_READ", JSONObject()) }
        f.reply(401, """{"error":"synthetic-fixture"}""")
        failure(ComposioError.AUTH) { c.execute("DOC_READ", JSONObject()) }
        f.reply(429, "{}", "7")
        val e = assertThrows(ComposioFailure::class.java) { c.execute("DOC_READ", JSONObject()) }
        assertEquals(ComposioError.RATE_LIMIT, e.code)
        assertEquals(7L, e.retryAfterSeconds)
        f.responses.add(SocketTimeoutException("synthetic-fixture"))
        failure(ComposioError.NETWORK) { c.execute("DOC_READ", JSONObject()) }
        f.reply(404, "{}")
        failure(ComposioError.NOT_FOUND) { c.execute("DOC_READ", JSONObject()) }
        assertEquals(6, f.calls.size)
    }
    @Test fun completedReceiptWithAnInstantChargeIsNotMistakenForProviderFailure() {
        val f = Fake(); val c = client(f, Sessions("trs_current"))
        f.reply(200, """{"result_type":"completed","data":{"id":"record"},"error":null,"instant_charge":{"amount":"0.02","currency":"USD","charged_by":"composio"}}""")
        assertEquals("record", c.execute("DOC_READ", JSONObject()).data?.getString("id"))
        assertEquals(1, f.calls.size)
    }

    private fun reviewedAccounts(f: Fake) {
        f.reply(200, """{"slug":"DOC_READ","name":"Read record","version":"20260903_00","toolkit":{"slug":"docs"},"tags":["readOnlyHint"],"instant":{"supported":true,"price":{"description":"0.02 USD"}}}""")
        f.reply(200, """{"slug":"docs","enabled":true,"type":"native","toolkit_type":"api","meta":{"categories":[{"slug":"documents"}]}}""")
        f.reply(200, """{"items":[{"id":"coup_a","user_id":"owner","status":"ACTIVE","is_disabled":false,"toolkit":{"slug":"docs"}},{"id":"coup_b","user_id":"owner","status":"ACTIVE","is_disabled":false,"toolkit":{"slug":"docs"}},{"id":"coup_wrong","user_id":"other","status":"ACTIVE","is_disabled":false,"toolkit":{"slug":"docs"}}]}""")
        f.reply(200, """{"config":{"workbench":{"enable":false,"tool_execution_enabled":false,"proxy_execution_enabled":false},"multi_account":{"enable":true,"require_explicit_selection":true}}}""")
    }

    @Test fun authenticatedDispatchUsesOwnerSelectedAccountAndReportsCharge() {
        val f = Fake(); val c = client(f, Sessions("trs_current"))
        reviewedAccounts(f)
        val review = c.review("DOC_READ")
        assertEquals(ComposioGate.Tier.STRICT, review.tier)
        assertEquals(listOf("coup_a", "coup_b"), review.accounts.map { it.id })
        failure(ComposioError.PROVIDER) { c.execute(review, "coup_wrong", JSONObject()) }
        assertEquals(4, f.calls.size)
        f.reply(200, """{"result_type":"completed","instant_charge":{"amount":"0.02","currency":"USD"},"data":{"id":"r3"}}""")
        val result = c.execute(review, "coup_b", JSONObject().put("id", "r3"))
        assertEquals("/api/v3.1/tool_router/session/trs_current/execute", f.calls.last().url.encodedPath)
        assertEquals("/api/v3.1/tools/DOC_READ", f.calls.first().url.encodedPath)
        assertEquals("coup_b", f.body(4).getString("account"))
        assertEquals("r3", f.body(4).getJSONObject("arguments").getString("id"))
        assertEquals("0.02", result.charge?.getString("amount"))
        assertEquals("USD", result.charge?.getString("currency"))
        assertEquals(5, f.calls.size)
    }

    @Test fun nativeExecutionNeedsAnAttendedOwnerAndDispatchesOnlyAfterOneExactDecision() = kotlinx.coroutines.runBlocking {
        val f = Fake(); val c = client(f, Sessions("trs_current"))
        val root = java.nio.file.Files.createTempDirectory("composio-jvm").toFile()
        try {
            val native = ComposioExecutionTool({ c }, root) { false }
            val args = JSONObject().put("tool_slug", "DOC_READ").put("arguments", JSONObject().put("id", "r3"))
            assertFalse(JSONObject(native.execute(args)).getBoolean("success"))
            assertTrue(f.calls.isEmpty())
            val approval = org.ecangi.agent.cleanv2.SessionToolApproval()
            val run = ComposioRun(approval)
            val owner = org.ecangi.agent.iaaa.phone.PhoneIntents.Owner("Run the read", "")
            reviewedAccounts(f)
            reviewedAccounts(f)
            f.reply(200, """{"result_type":"completed","instant_charge":{"amount":"0.02","currency":"USD"},"data":{"id":"r3"}}""")
            val first = async(run + owner) { native.execute(args) }
            val card = approval.pending.filterNotNull().first()
            assertTrue(card.preview.contains("may incur a charge"))
            assertTrue(card.preview.contains("id: r3"))
            assertEquals(4, f.calls.size)
            assertFalse(card.connector!!.allowRemember)
            card.connector.submit("coup_b", "CONFIRM", false)
            val receipt = JSONObject(first.await())
            assertTrue(receipt.getBoolean("success"))
            assertEquals("coup_b", f.body(8).getString("account"))
            assertEquals("0.02", receipt.getJSONObject("instant_charge").getString("amount"))
            val audit = root.resolve("composio-action-log").listFiles()!!.single { it.name.endsWith(".json") }
            val entry = JSONObject(org.ecangi.agent.iaaa.deepmemory.SecureJson.text(audit)!!)
            assertEquals("coup_b", entry.getString("account"))
            assertEquals("owner", entry.getString("ordered_by"))
            assertEquals("completed", entry.getString("result"))
            assertFalse(entry.toString().contains("synthetic-fixture"))
            assertFalse(run.reserve("DOC_READ", args.getJSONObject("arguments")))
            assertEquals(1, f.calls.count { it.url.pathSegments.last() == "execute" })
        } finally { root.deleteRecursively() }
    }

    @Test fun crossOriginRedirectIsNeverFollowed() {
        val f = Fake()
        f.reply(302, "{}")
        failure(ComposioError.PROVIDER) { client(f, Sessions("trs_old")).toolkits() }
        assertEquals(1, f.calls.size)
        assertEquals("backend.composio.dev", f.calls.single().url.host)
    }
}
