package org.ecangi.agent.iaaa.composio

import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposioAccountsTest {
    private val calls = mutableListOf<Request>()
    private fun accounts(answer: (String) -> Pair<Int, String>) = ComposioAccounts({ "fixture" },
        OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request().also { calls += it }
            val (code, body) = answer(r.method + " " + r.url.pathSegments.last())
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).message("x").code(code)
                .body(body.toResponseBody()).build()
        }.build())
    private fun row(id: String, status: String = "ACTIVE", user: String = "owner") =
        """{"id":"$id","user_id":"$user","status":"$status","is_disabled":false,"alias":"mine","toolkit":{"slug":"slack"}}"""
    private fun list(vararg rows: String) = 200 to """{"items":[${rows.joinToString()}]}"""
    private val revoked = 200 to """{"connected_account":{"id":"ca_1","status":"REVOKED"}}"""

    private fun end(revoke: Pair<Int, String>, delete: Pair<Int, String>, after: () -> Pair<Int, String>) =
        accounts { when (it) { "POST revoke" -> revoke; "DELETE ca_1" -> delete; else -> after() } }.disconnect("ca_1")

    @Test fun `an account counts as gone only when the list no longer has it`() {
        assertEquals(ComposioAccounts.End.GONE, end(revoked, 200 to "{}") { list(row("ca_2")) })
        assertEquals("the app cannot withdraw by program", ComposioAccounts.End.GONE_APP_NOT_CONFIRMED,
            end(400 to "{}", 200 to "{}") { list() })
        assertEquals("the service said yes, the list says no", ComposioAccounts.End.STILL_LINKED,
            end(400 to "{}", 200 to """{"success":true}""") { list(row("ca_1")) })
        assertEquals(ComposioAccounts.End.STILL_LINKED, end(500 to "{}", 500 to "{}") { list(row("ca_1")) })
    }

    @Test fun `without a list afterwards the result is not known`() {
        assertEquals(ComposioAccounts.End.UNKNOWN, end(revoked, 200 to "{}") { 500 to "{}" })
        assertEquals(ComposioAccounts.End.UNKNOWN, end(revoked, 200 to "{}") { throw IOException("down") })
        assertEquals("a list cut short proves nothing", ComposioAccounts.End.UNKNOWN,
            end(revoked, 200 to "{}") { 200 to """{"items":[],"next_cursor":"more"}""" })
    }

    @Test fun malformedOwnAccountRowsDoNotProveThatTheAccountIsGone() {
        val malformed = """{"id":"ca_1","user_id":"owner","status":"ACTIVE"}"""
        assertEquals(ComposioAccounts.End.UNKNOWN, end(revoked, 200 to "{}") { list(malformed) })
        assertEquals(ComposioAccounts.End.UNKNOWN, end(revoked, 200 to "{}") { list("null") })
    }

    @Test fun revokeReceiptForAnotherAccountCannotProveTheRequestedRevocation() {
        val wrong = 200 to """{"connected_account":{"id":"ca_9","status":"REVOKED"}}"""
        assertEquals(ComposioAccounts.End.GONE_APP_NOT_CONFIRMED, end(wrong, 200 to "{}") { list() })
    }

    @Test fun `a refused key and a foreign name send no delete`() {
        assertEquals(ComposioError.AUTH, assertThrows(ComposioFailure::class.java) {
            end(401 to "{}", 200 to "{}") { list() } }.code)
        assertTrue(calls.none { it.method == "DELETE" })
        calls.clear()
        listOf("ca_direct_12", "../ca_1", "x", "ca_").forEach { id ->
            assertThrows(ComposioFailure::class.java) { accounts { list() }.disconnect(id) }
        }
        assertTrue(calls.isEmpty())
    }

    @Test fun `only his own accounts are listed with their state`() {
        val rows = accounts { list(row("ca_1", "EXPIRED"), row("ca_9", user = "someone")) }.list()
        assertEquals(listOf(ComposioAccounts.Row("ca_1", "slack", "mine", "expired")), rows)
        assertEquals("owner", calls.single().url.queryParameter("user_ids"))
        assertEquals("backend.composio.dev", calls.single().url.host)
    }
}
