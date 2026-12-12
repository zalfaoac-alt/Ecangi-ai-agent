package org.ecangi.agent.iaaa.composio

import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GmailSendDraftTest {
    private fun draft() = JSONObject().put("recipient_email", "friend@example.test")
        .put("recipient_name", "Example Friend").put("subject", "Exact subject")
        .put("body", "First line.\nLast line with  two spaces.")

    @Test fun onlyTheCompleteUnambiguousPlainTextEnvelopeIsAllowed() {
        val valid = checkNotNull(GmailSendDraft.parse(draft()))
        assertTrue(valid.preview(false).contains("Example Friend"))
        assertTrue(valid.preview(false).contains("Attachments: none"))
        assertTrue(valid.preview(false).endsWith(draft().getString("body")))
        assertFalse(valid.payload().has("recipient_name"))
        assertFalse(valid.payload().getBoolean("is_html"))
        listOf("friend@example.test,other@example.test", "me", "Example <friend@example.test>",
            "friend@example.test\r\nBcc:other@example.test").forEach {
            assertNull(GmailSendDraft.parse(draft().put("recipient_email", it)))
        }
        listOf("attachment", "attachments", "bcc", "cc", "from_email", "user_id").forEach {
            assertNull(GmailSendDraft.parse(draft().put(it, "not in the approved envelope")))
        }
        assertNull(GmailSendDraft.parse(draft().put("is_html", true)))
        assertNull(GmailSendDraft.parse(draft().put("recipient_name", "Example\u202Eevil")))
        assertNull(GmailSendDraft.parse(draft().put("body", "invisible\u0000control")))
    }

    @Test fun unverifiedAttachmentDoesNotReachApprovalOrProvider() = runBlocking {
        val f = Fake()
        val root = Files.createTempDirectory("gmail-send-attachment-jvm").toFile()
        try {
            val approval = SessionToolApproval()
            val tool = ComposioExecutionTool({ f.client }, root, stopped = { false })
            val args = call().apply {
                getJSONObject("arguments").put("attachment", JSONObject().put("name", "unverified-fixture"))
            }
            val receipt = kotlinx.coroutines.withContext(ComposioRun(approval) + PhoneIntents.Owner("Send the reviewed email")) {
                JSONObject(tool.execute(args))
            }
            assertFalse(receipt.getBoolean("success"))
            assertNull(approval.pending.value)
            assertTrue(f.sent.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun receiptRequiresAnActualMessageId() {
        assertEquals("message_1", GmailSendDraft.sentMessageId(JSONObject("""{"id":"message_1"}""")))
        assertEquals("message_2", GmailSendDraft.sentMessageId(
            JSONObject("""{"successful":true,"data":{"id":"message_2","threadId":"t"}}""")))
        for (data in listOf(null, "{}", """{"threadId":"thread","draft_id":"draft"}""",
            """{"id":42}""", """{"id":"x","success":false}""", """{"data":{"id":"x"}}""",
            """{"successful":true,"id":"outer","data":{"id":"inner"}}""")) {
            assertNull(GmailSendDraft.sentMessageId(data?.let(::JSONObject)))
        }
    }

    @Test fun misclassifiedSendStillRequiresTypedSingleUseExactConsentAndReturnsMessageId() = runBlocking {
        withTimeout(5_000) {
            val f = Fake()
            val root = Files.createTempDirectory("gmail-send-jvm").toFile()
            try {
                val tool = ComposioExecutionTool({ f.client }, root, stopped = { false })
                val approval = SessionToolApproval()
                val args = call()
                val run = ComposioRun(approval)
                val execute = async(run + PhoneIntents.Owner("Send the reviewed email")) { JSONObject(tool.execute(args)) }
                val presentation = async { approval.pending.filterNotNull().first() }
                val pending = select {
                    presentation.onAwait { it }
                    execute.onAwait { throw AssertionError("Gmail execution returned before exact consent") }
                }
                val card = checkNotNull(pending.connector)
                assertTrue(card.strict)
                assertFalse(card.allowRemember)
                assertEquals(listOf("ca_test" to "Fixture account (ca_test)"), card.accounts)
                assertTrue(pending.preview.contains("friend@example.test"))
                assertTrue(pending.preview.contains("Exact subject"))
                assertTrue(pending.preview.contains("Example Friend"))
                assertTrue(pending.preview.endsWith(draft().getString("body")))
                approval.decide(pending.id, true)
                card.submit("ca_test", "yes", false)
                card.submit("ca_other", "CONFIRM", false)
                card.submit("ca_test", "CONFIRM", true)
                assertFalse(execute.isCompleted)
                assertEquals(0, f.sent.size)
                // A later change to the caller's JSON cannot alter the reviewed and dispatched snapshot.
                args.getJSONObject("arguments").put("recipient_email", "different@example.test").put("body", "not reviewed")
                card.submit("ca_test", "CONFIRM", false)
                val receipt = execute.await()
                assertEquals("message_fixture", receipt.getString("message_id"))
                assertTrue(receipt.getBoolean("success"))
                assertFalse(receipt.getBoolean("read_only"))
                val sent = f.sent.single()
                assertEquals("ca_test", sent.getString("account"))
                assertTrue(sent.getJSONObject("arguments").similar(checkNotNull(GmailSendDraft.parse(draft())).payload()))
                card.submit("ca_test", "CONFIRM", false)
                val repeat = async(run + PhoneIntents.Owner("Send the reviewed email")) { JSONObject(tool.execute(call())) }
                approval.pending.filterNotNull().first().connector!!.submit("ca_test", "CONFIRM", false)
                assertFalse(repeat.await().getBoolean("success"))
                assertEquals(1, f.sent.size)
            } finally { root.deleteRecursively() }
        }
    }

    @Test fun deniedOrChangedReviewNeverSendsAndUncertainReceiptCannotRetry() = runBlocking {
        withTimeout(5_000) {
            val f = Fake()
            f.readOnlyHint = false
            val root = Files.createTempDirectory("gmail-send-receipt-jvm").toFile()
            try {
                val tool = ComposioExecutionTool({ f.client }, root, stopped = { false })
                val approval = SessionToolApproval()
                val context = ComposioRun(approval) + PhoneIntents.Owner("Send the reviewed email")
                fun ask() = async(context) { JSONObject(tool.execute(call())) }
                val denied = ask()
                approval.decide(approval.pending.filterNotNull().first().id, false)
                assertFalse(denied.await().getBoolean("success"))
                assertTrue(f.sent.isEmpty())

                val changed = ask()
                val pending = approval.pending.filterNotNull().first()
                f.version = "fixture_v2"
                pending.connector!!.submit("ca_test", "CONFIRM", false)
                assertEquals("REVIEW_CHANGED", changed.await().getJSONObject("error").getString("code"))
                assertTrue(f.sent.isEmpty())

                f.result = """{"result_type":"completed","data":{"threadId":"only_a_thread"}}"""
                val unknowable = ask()
                approval.pending.filterNotNull().first().connector!!.submit("ca_test", "CONFIRM", false)
                val receipt = unknowable.await()
                assertFalse(receipt.getBoolean("success"))
                assertEquals("OUTCOME_UNKNOWN", receipt.getString("result_type"))
                assertEquals(1, f.sent.size)
                assertFalse(ask().await().getBoolean("success"))
                assertNull(approval.pending.value)
                assertEquals(1, f.sent.size)
            } finally { root.deleteRecursively() }
        }
    }

    private fun call() = JSONObject().put("tool_slug", GmailSendDraft.SLUG).put("arguments", draft())

    private class Fake {
        val sent = CopyOnWriteArrayList<JSONObject>()
        @Volatile var version = "fixture_v1"
        @Volatile var readOnlyHint = true
        @Volatile var result = """{"result_type":"completed","data":{"id":"message_fixture","threadId":"thread_fixture"}}"""
        val client = ComposioClient({ "synthetic-fixture" }, object : ComposioSessionStore {
            override fun read() = "trs_fixture"
            override fun write(id: String?) = Unit
        }, OkHttpClient.Builder().addInterceptor { chain ->
            val request: Request = chain.request()
            val body = when (request.url.encodedPath.substringAfterLast('/')) {
                GmailSendDraft.SLUG -> """{"slug":"GMAIL_SEND_EMAIL","name":"Send Gmail","version":"$version","toolkit":{"slug":"gmail"},"tags":["${if (readOnlyHint) "readOnlyHint" else "createHint"}"]}"""
                "gmail" -> """{"slug":"gmail","enabled":true,"type":"native","toolkit_type":"api","meta":{"categories":[{"slug":"email"}]}}"""
                "connected_accounts" -> """{"items":[{"id":"ca_test","alias":"Fixture account","user_id":"owner","status":"ACTIVE","is_disabled":false,"toolkit":{"slug":"gmail"}}]}"""
                "trs_fixture" -> """{"config":{"workbench":{"enable":false,"tool_execution_enabled":false,"proxy_execution_enabled":false},"multi_account":{"enable":true,"require_explicit_selection":true}}}"""
                "execute" -> {
                    sent += JSONObject(Buffer().apply { checkNotNull(request.body).writeTo(this) }.readUtf8())
                    result
                }
                else -> error("Unexpected fixture request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Synthetic fixture")
                .body(body.toResponseBody()).build()
        }.build())
    }
}
