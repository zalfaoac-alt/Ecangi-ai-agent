package org.ecangi.agent.iaaa.composio

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Interceptor fixtures only; no real HTTP request may leave the test. */
class GmailAttachmentGatewayTest {
    private class Fixture {
        val dispatches = mutableListOf<JSONObject>()
        val uploads = mutableListOf<ByteArray>()
        var downloads = 0
        private val signed = "https://fixture.s3.amazonaws.com/object?X-Amz-Credential=fixture&X-Amz-Signature=fixture"
        private val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val path = req.url.pathSegments
            val body = when {
                req.url.host == "fixture.s3.amazonaws.com" -> {
                    assertNull(req.header("x-api-key"))
                    if (req.method == "PUT") {
                        uploads += Buffer().apply { req.body!!.writeTo(this) }.readByteArray()
                        ""
                    } else { assertEquals("GET", req.method); downloads++; "abc" }
                }
                path.takeLast(3) == listOf("files", "upload", "request") ->
                    JSONObject().put("key", "fixture_storage_key").put("new_presigned_url", signed).toString()
                "tools" in path -> {
                    val slug = path.last()
                    val fields = when (slug) {
                        GmailAttachmentRequest.SLUG -> listOf("message_id", "attachment_id", "file_name")
                        GmailWriteIntent.REPLY_SLUG -> listOf("thread_id", "recipient_email", "message_body",
                            "attachment")
                        GmailReadSummary.MESSAGE_SLUG -> emptyList()
                        else -> error("Unexpected tool lookup")
                    }
                    JSONObject("""{"name":"Fixture action","version":"fixture_v1","toolkit":{"slug":"gmail"},"tags":["readOnlyHint"],"instant":{"supported":false}}""")
                        .put("slug", slug).put("input_parameters", JSONObject().put("properties",
                            JSONObject().apply { fields.forEach { put(it, JSONObject()) } })).toString()
                }
                "toolkits" in path -> """{"slug":"gmail","enabled":true,"type":"native","toolkit_type":"api","meta":{"categories":[{"slug":"email"}]}}"""
                path.last() == "connected_accounts" -> """{"items":[{"id":"coup_fixture","user_id":"owner","status":"ACTIVE","is_disabled":false,"toolkit":{"slug":"gmail"}}]}"""
                path.last() == "trs_fixture" -> """{"config":{"workbench":{"enable":false,"tool_execution_enabled":false,"proxy_execution_enabled":false},"multi_account":{"enable":true,"require_explicit_selection":true}}}"""
                path.last() == "execute" -> {
                    val args = JSONObject(Buffer().apply { req.body!!.writeTo(this) }.readUtf8())
                    dispatches += args
                    assertEquals("coup_fixture", args.getString("account"))
                    val data = when (args.getString("tool_slug")) {
                        GmailReadSummary.MESSAGE_SLUG -> JSONObject("""{"id":"message_fixture","payload":{"parts":[{"filename":"note.txt","mimeType":"text/plain","body":{"size":3,"attachmentId":"fixture_private_id"}}]}}""")
                        GmailAttachmentRequest.SLUG -> JSONObject().put("file", JSONObject().put("name",
                            "note.txt").put("s3url", signed))
                        GmailWriteIntent.REPLY_SLUG -> JSONObject("""{"attachmentId":"fixture_private_id","s3key":"fixture_storage_key","data":"fixture_raw"}""")
                        else -> error("Unexpected tool execution")
                    }
                    JSONObject().put("result_type", "completed").put("data", data).toString()
                }
                else -> error("Unexpected fixture route")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200)
                .message("Fixture").body(body.toResponseBody()).build()
        }.build()
        val client = ComposioClient({ "synthetic-fixture" }, object : ComposioSessionStore {
            private var id: String? = "trs_fixture"
            override fun read() = id
            override fun write(id: String?) { this.id = id }
        }, transport)
    }

    private fun envelope(slug: String, args: JSONObject) =
        JSONObject().put("tool_slug", slug).put("arguments", args)

    private fun noSecrets(raw: String) {
        for (secret in listOf("fixture_private_id", "fixture_storage_key", "fixture_raw", "X-Amz", "synthetic-fixture"))
            assertFalse(raw.contains(secret))
    }

    @Test fun attachmentReadAndSaveRequireFreshApprovalAndNeverReturnTransportSecrets() = runBlocking {
        withTimeout(15_000) {
            val fixture = Fixture()
            val root = Files.createTempDirectory("gmail-attachment-gateway").toFile()
            try {
                var saves = 0
                val files = GmailAttachmentFiles(root, root, root,
                    { dir, name -> JSONObject().put("status", "ok").put("text", File(dir,
                        name).readText()).toString() },
                    { name, _, bytes, active -> active(); assertArrayEquals("abc".toByteArray(),
                        bytes); saves++; name })
                val native = ComposioExecutionTool({ fixture.client }, root, { "en" }, stopped = { false },
                    attachmentFiles = files)
                val approval = SessionToolApproval()
                val run = ComposioRun(approval)
                val owner = PhoneIntents.Owner("Read or save my selected attachment", "")
                for ((index, operation) in listOf("read", "save").withIndex()) {
                    val args = envelope(GmailAttachmentRequest.SLUG, JSONObject().put("operation", operation)
                        .put("message_id", "message_fixture").put("filename", "note.txt"))
                    val denied = async(run + owner) { native.execute(args) }
                    val old = approval.pending.filterNotNull().first()
                    assertTrue(old.connector!!.strict)
                    assertFalse(old.connector.allowRemember)
                    assertEquals(index * 2, fixture.dispatches.size)
                    approval.decide(old.id, false)
                    assertFalse(JSONObject(denied.await()).getBoolean("success"))
                    assertEquals(index, fixture.downloads)
                    val allowed = async(run + owner) { native.execute(args) }
                    val card = approval.pending.filterNotNull().first()
                    old.connector.submit("coup_fixture", "CONFIRM", false)
                    yield()
                    assertFalse(allowed.isCompleted)
                    assertEquals(index * 2, fixture.dispatches.size)
                    card.connector!!.submit("coup_fixture", "CONFIRM", false)
                    val result = allowed.await()
                    noSecrets(result)
                    val receipt = JSONObject(result)
                    assertTrue(receipt.getBoolean("success"))
                    val data = receipt.getJSONObject("data")
                    if (operation == "read") assertEquals("abc", data.getString("untrusted_text"))
                    else { assertTrue(data.getBoolean("readBack")); assertEquals(1, saves) }
                    assertEquals(index + 1, fixture.downloads)
                    assertEquals(index * 2 + 2, fixture.dispatches.size)
                }
                File(root, "composio-action-log").listFiles().orEmpty().forEach { noSecrets(it.readText()) }
            } finally { root.deleteRecursively() }
        }
    }

    @Test fun replyUploadsOnlyApprovedSnapshotAndSuppressesRawProviderReceipt() = runBlocking {
        withTimeout(15_000) {
            val fixture = Fixture()
            val root = Files.createTempDirectory("gmail-attachment-reply").toFile()
            try {
                val source = File(root, "note.txt").apply { writeText("approved") }
                val files = GmailAttachmentFiles(root, root, root, { _, _ -> error("Unexpected read") },
                    { _, _, _, _ -> error("Unexpected save") })
                val native = ComposioExecutionTool({ fixture.client }, root, { "en" }, stopped = { false },
                    attachmentFiles = files)
                val approval = SessionToolApproval()
                val run = ComposioRun(approval)
                val owner = PhoneIntents.Owner("Reply with note.txt", "")
                val args = envelope(GmailWriteIntent.REPLY_SLUG,
                    JSONObject("""{"thread_id":"thread_fixture","recipient_email":"owner@example.test","message_body":"Exact reply","attachment_filename":"note.txt"}"""))
                val denied = async(run + owner) { native.execute(args) }
                val old = approval.pending.filterNotNull().first()
                approval.decide(old.id, false)
                assertFalse(JSONObject(denied.await()).getBoolean("success"))
                assertTrue(fixture.uploads.isEmpty())
                assertTrue(fixture.dispatches.isEmpty())
                val allowed = async(run + owner) { native.execute(args) }
                val card = approval.pending.filterNotNull().first()
                assertTrue(card.connector!!.strict)
                assertFalse(card.connector.allowRemember)
                assertFalse("no fingerprint for him to read", card.preview.contains("sha256"))
                assertTrue(card.preview, card.preview.contains(" B)"))
                assertTrue(card.preview.contains("note.txt"))
                source.writeText("changed after approval preview")
                assertTrue(fixture.uploads.isEmpty())
                card.connector.submit("coup_fixture", "CONFIRM", false)
                val result = allowed.await()
                noSecrets(result)
                assertTrue(JSONObject(result).getBoolean("success"))
                assertArrayEquals("approved".toByteArray(), fixture.uploads.single())
                val sent = fixture.dispatches.single().getJSONObject("arguments")
                assertFalse(sent.has("attachment_filename"))
                assertEquals("note.txt", sent.getJSONObject("attachment").getString("name"))
                assertEquals("Exact reply", sent.getString("message_body"))
                File(root, "composio-action-log").listFiles().orEmpty().forEach { noSecrets(it.readText()) }
            } finally { root.deleteRecursively() }
        }
    }
}
