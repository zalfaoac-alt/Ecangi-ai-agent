package org.ecangi.agent.iaaa.composio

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
    @Test fun crossOriginRedirectIsNeverFollowed() {
        val f = Fake()
        f.reply(302, "{}")
        failure(ComposioError.PROVIDER) { client(f, Sessions("trs_old")).toolkits() }
        assertEquals(1, f.calls.size)
        assertEquals("backend.composio.dev", f.calls.single().url.host)
    }
}
