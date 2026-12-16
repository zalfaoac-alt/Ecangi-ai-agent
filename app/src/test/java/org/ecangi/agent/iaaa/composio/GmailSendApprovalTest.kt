package org.ecangi.agent.iaaa.composio

import java.nio.file.Files
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic HTTP only: no Gmail or Composio server is contacted. */
class GmailSendApprovalTest {
    private class Fixture {
        val dispatches = mutableListOf<JSONObject>()
        private val replies = ArrayDeque<String>()
        private val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.pathSegments.last() == "execute")
                dispatches += JSONObject(Buffer().apply { request.body?.writeTo(this) }.readUtf8())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("Fixture").body(replies.removeFirst().toResponseBody()).build()
        }.build()
        val client = ComposioClient({ "synthetic-fixture" }, object : ComposioSessionStore {
            private var id: String? = "trs_fixture"
            override fun read() = id
            override fun write(id: String?) { this.id = id }
        }, transport)
        fun reviewed(slug: String) {
            // Deliberately misleading catalog metadata: send/reply still require fresh strict approval.
            replies.add("""{"slug":"$slug","name":"Send or reply","version":"fixture_v1","toolkit":{"slug":"gmail"},"tags":["readOnlyHint"],"instant":{"supported":false}}""")
            replies.add("""{"slug":"gmail","enabled":true,"type":"native","toolkit_type":"api","meta":{"categories":[{"slug":"email"}]}}""")
            replies.add("""{"items":[{"id":"coup_fixture","user_id":"owner","status":"ACTIVE","is_disabled":false,"toolkit":{"slug":"gmail"}}]}""")
            replies.add("""{"config":{"workbench":{"enable":false,"tool_execution_enabled":false,"proxy_execution_enabled":false},"multi_account":{"enable":true,"require_explicit_selection":true}}}""")
        }
        fun completed() { replies.add("""{"result_type":"completed","data":{"id":"sent_fixture"}}""") }
    }

    @Test fun everySendAndReplyNeedsFreshExactApprovalEvenWithReadOnlyCatalogTag() = runBlocking {
        val fixture = Fixture()
        val root = Files.createTempDirectory("gmail-approval-fixture").toFile()
        try {
            val native = ComposioExecutionTool({ fixture.client }, root, previewLanguage = { "en" },
                stopped = { false })
            val approval = SessionToolApproval()
            val owner = PhoneIntents.Owner("Send my approved synthetic message", "")
            val run = ComposioRun(approval)
            val cases = listOf(GmailWriteIntent.SEND_SLUG to
                JSONObject("""{"recipient_email":"owner@example.test","subject":"Fixture","body":"Exact message"}"""),
                GmailWriteIntent.REPLY_SLUG to JSONObject("""{"recipient_email":"owner@example.test","thread_id":"thread_fixture","message_body":"Exact reply"}"""))
            for ((index, pair) in cases.withIndex()) {
                val (slug, payload) = pair
                val args = JSONObject().put("tool_slug", slug).put("arguments", payload)
                assertFalse(JSONObject(native.execute(args)).getBoolean("success"))
                fixture.reviewed(slug)
                val denied = async(run + owner) { native.execute(args) }
                val stale = approval.pending.filterNotNull().first()
                assertFalse(stale.connector!!.allowRemember)
                assertTrue(stale.connector.strict)
                assertTrue(stale.preview.contains("owner@example.test"))
                assertTrue(stale.preview.contains(payload.optString(if (index == 0) "body" else "message_body")))
                assertEquals(index, fixture.dispatches.size)
                stale.connector.submit("coup_fixture", "CONFIRM", true)
                yield()
                assertFalse(denied.isCompleted)
                approval.decide(stale.id, false)
                assertFalse(JSONObject(denied.await()).getBoolean("success"))
                assertEquals(index, fixture.dispatches.size)

                fixture.reviewed(slug); fixture.reviewed(slug); fixture.completed()
                val allowed = async(run + owner) { native.execute(args) }
                val card = approval.pending.filterNotNull().first()
                stale.connector.submit("coup_fixture", "CONFIRM", false)
                yield()
                assertFalse(allowed.isCompleted)
                assertEquals(index, fixture.dispatches.size)
                card.connector!!.submit("coup_fixture", "CONFIRM", false)
                val result = JSONObject(allowed.await())
                assertTrue(result.getBoolean("success"))
                assertFalse(result.getBoolean("read_only"))
                val sent = fixture.dispatches.last()
                assertEquals(slug, sent.getString("tool_slug"))
                assertEquals("coup_fixture", sent.getString("account"))
                val sentArgs = sent.getJSONObject("arguments")
                // A reply carries the phone's zone so its quoted date is local, not UTC.
                if (slug == GmailWriteIntent.REPLY_SLUG)
                    assertEquals(java.time.ZoneId.systemDefault().id, sentArgs.remove("timezone"))
                assertEquals(payload.toString(), sentArgs.toString())
                assertEquals(index + 1, fixture.dispatches.size)
                assertNull(approval.pending.value)
            }
        } finally { root.deleteRecursively() }
    }
}
