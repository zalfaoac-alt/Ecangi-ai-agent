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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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
        val workbench = f.body(0).getJSONObject("workbench")
        assertFalse(workbench.getBoolean("enable_tool_execution"))
        assertFalse(workbench.getBoolean("enable_proxy_execution"))
        assertFalse(f.body(0).getJSONObject("proxy_execute").getBoolean("enable"))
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
    @Test fun liveDefaultFlagsAreRejectedBeforeLinkAndNeverSaved() {
        val f = Fake(); val saved = Sessions()
        f.reply(201, """{"session_id":"trs_live_shape","config":{"workbench":{"enable":false,"tool_execution_enabled":true,"proxy_execution_enabled":true}}}""")
        failure(ComposioError.PROVIDER) { client(f, saved).link("gmail") }
        assertNull(saved.value)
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
    @Test fun malformedCompletionFlagsAndDataCannotCertifyASuccessfulProviderReceipt() {
        val f = Fake(); val c = client(f, Sessions("trs_current"))
        for (body in listOf(
            """{"result_type":"completed","success":"false","data":{"id":"fixture"}}""",
            """{"result_type":"completed","success":0,"data":{"id":"fixture"}}""",
            """{"result_type":"completed","data":{"successful":"false","id":"fixture"}}""",
            """{"result_type":"completed","data":{"success":"true","id":"fixture"}}""",
            """{"result_type":"completed","data":"not-an-object"}""")) {
            f.reply(200, body)
            failure(ComposioError.PROVIDER) { c.execute("DOC_READ", JSONObject()) }
        }
        f.reply(200, """{"result_type":"completed","success":true,"data":{"successful":true,"id":"fixture"}}""")
        assertEquals("fixture", c.execute("DOC_READ", JSONObject()).data?.getString("id"))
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

    @Test fun nativeExecutionNeedsAnAttendedOwnerAndDispatchesOnlyAfterOneExactDecision() =
        kotlinx.coroutines.runBlocking {
        val f = Fake(); val c = client(f, Sessions("trs_current"))
        val root = java.nio.file.Files.createTempDirectory("composio-jvm").toFile()
        try {
            val native = ComposioExecutionTool({ c }, root, stopped = { false })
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
            card.connector.submit("coup_b", false)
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

    private fun approvalPreview(language: String, toolMetadata: String = "", category: String = "email"): String =
        kotlinx.coroutines.runBlocking {
            val originalLocale = java.util.Locale.getDefault()
            val root = java.nio.file.Files.createTempDirectory("composio-preview").toFile()
            try {
                java.util.Locale.setDefault(java.util.Locale.forLanguageTag(language))
                val f = Fake()
                val c = client(f, Sessions("trs_current"))
                f.reply(200, """{"slug":"MAIL_SEND","name":"Send email","version":"v1","toolkit":{"slug":"mail"},"tags":["createHint"]$toolMetadata}""")
                f.reply(200, """{"slug":"mail","enabled":true,"type":"native","toolkit_type":"api","meta":{"categories":[{"slug":"$category"}]}}""")
                f.reply(200, """{"items":[{"id":"coup_a","user_id":"owner","status":"ACTIVE","is_disabled":false,"toolkit":{"slug":"mail"}}]}""")
                f.reply(200, """{"config":{"workbench":{"enable":false,"tool_execution_enabled":false,"proxy_execution_enabled":false},"multi_account":{"enable":true,"require_explicit_selection":true}}}""")
                val approvals = org.ecangi.agent.cleanv2.SessionToolApproval()
                val owner = org.ecangi.agent.iaaa.phone.PhoneIntents.Owner("Send this email", "")
                val native = ComposioExecutionTool({ c }, root, stopped = { false })
                val args = JSONObject().put("tool_slug", "MAIL_SEND").put("arguments",
                    JSONObject().put("body", "Hello,\n\tSecond line.\r\u202e\u0000\nLast line."))
                val execution = async(ComposioRun(approvals) + owner) { native.execute(args) }
                val request = approvals.pending.filterNotNull().first()
                val strict = category == "payments" || !toolMetadata.contains("supported")
                assertEquals(strict, request.connector!!.strict)
                approvals.decide(request.id, false)
                assertFalse(JSONObject(execution.await()).getBoolean("success"))
                assertEquals(4, f.calls.size)
                request.preview
            } finally {
                java.util.Locale.setDefault(originalLocale)
                root.deleteRecursively()
            }
        }

    @Test fun aPaymentWaitsForHisYesOnACardThatSpeaksOfHisMoney() = kotlinx.coroutines.runBlocking {
        val root = java.nio.file.Files.createTempDirectory("composio-payment").toFile()
        try {
            val f = Fake()
            val c = client(f, Sessions("trs_current"))
            f.reply(200,
                """{"slug":"MAIL_SEND","name":"Send","version":"v1","toolkit":{"slug":"mail"},"tags":["createHint"]}""")
            f.reply(200,
                """{"slug":"mail","enabled":true,"type":"native","toolkit_type":"api",
                    "meta":{"categories":[{"slug":"payments"}]}}""")
            f.reply(200,
                """{"items":[{"id":"coup_a","user_id":"owner","status":"ACTIVE","is_disabled":false,
                    "toolkit":{"slug":"mail"}}]}""")
            f.reply(200,
                """{"config":{"workbench":{"enable":false,"tool_execution_enabled":false,
                    "proxy_execution_enabled":false},"multi_account":{"enable":true,"require_explicit_selection":true}}}""")
            val approvals = org.ecangi.agent.cleanv2.SessionToolApproval()
            val owner = org.ecangi.agent.iaaa.phone.PhoneIntents.Owner("Pay this", "")
            val tool = ComposioExecutionTool({ c }, root, stopped = { false })
            fun order(args: JSONObject) = JSONObject().put("tool_slug", "MAIL_SEND").put("arguments", args)
            val answer = async(ComposioRun(approvals) + owner) { tool.execute(order(JSONObject().put("amount", "5"))) }
            val card = approvals.pending.filterNotNull().first()
            assertTrue(card.preview, card.preview.contains("This touches your money") &&
                card.preview.contains("amount: 5"))
            assertTrue(card.connector!!.strict && !card.connector.allowRemember)
            approvals.decide(card.id, false)
            assertEquals("DENIED_OR_TIMED_OUT", JSONObject(answer.await()).getJSONObject("error").getString("code"))
            assertEquals("reviewed only, never dispatched", 4, f.calls.size)
        } finally { root.deleteRecursively() }
    }

    @Test fun approvalPreviewKeepsEmailLinesAndTabsButEscapesOtherControls() {
        val preview = approvalPreview("en")
        assertTrue(preview.contains("body: Hello,\n\tSecond line.\\u000d\\u202e\\u0000\nLast line."))
        assertFalse(preview.any { it == '\r' || it == '\u202e' || it == '\u0000' })
    }

    @Test fun approvalPreviewUsesArabicLabelsWithoutChangingProviderContent() {
        val preview = approvalPreview("ar", ""","instant":{"supported":false}""")
        assertTrue(preview.contains("الإجراء: Send email"))
        assertTrue(preview.contains("الأداة: MAIL_SEND"))
        assertTrue(preview.contains("التفاصيل:"))
        assertFalse(preview.contains("Tool:"))
    }

    @Test fun onlyExplicitPricingShowsTheChargeWarning() {
        val warning = "قد يترتب رسوم"
        val approval = "يتطلب موافقتك لأنه يغيّر شيئاً في حسابك"
        for (metadata in listOf(""","price":{}""", ""","instant_charge":{}""", ""","instant":{"price":{}}""")) {
            assertTrue(approvalPreview("ar", metadata).contains(warning))
        }
        assertTrue(approvalPreview("ar").contains(approval))
        assertFalse(approvalPreview("ar").contains(warning))
        assertTrue(approvalPreview("ar", ""","instant":{"supported":false}""").contains(approval))
    }

    @Test fun crossOriginRedirectIsNeverFollowed() {
        val f = Fake()
        f.reply(302, "{}")
        failure(ComposioError.PROVIDER) { client(f, Sessions("trs_old")).toolkits() }
        assertEquals(1, f.calls.size)
        assertEquals("backend.composio.dev", f.calls.single().url.host)
    }
    @Test fun sessionToolkitStatusRequiresActiveAndDoesNotConfusePendingWithConnected() {
        val f = Fake()
        f.reply(200, """{"items":[
            {"slug":"gmail","enabled":true,"is_no_auth":false,"connected_account":{"status":"ACTIVE"}},
            {"slug":"googlecalendar","enabled":true,"is_no_auth":false,"connected_account":{"status":"INITIATED"}},
            {"slug":"googledrive","enabled":true,"is_no_auth":false,"connected_account":{"id":"fake"}}]}""")
        val rows = client(f, Sessions("trs_current")).toolkits().associateBy { it.slug }
        assertTrue(rows.getValue("gmail").connected)
        assertFalse(rows.getValue("googlecalendar").connected)
        assertFalse(rows.getValue("googledrive").connected)
        assertEquals("GET", f.calls.single().method)
        assertEquals("/api/v3.1/tool_router/session/trs_current/toolkits", f.calls.single().url.encodedPath)
    }
    @Test fun statusRequestFiltersByTheExactToolkitAndKeepsTheLinkUrlOutOfTheResponse() {
        val f = Fake()
        f.reply(200, """{"items":[{"slug":"gmail","enabled":true,"is_no_auth":false,
            "connected_account":{"status":"ACTIVE","id":"coup_fixture","redirect_url":"https://internal.example.test/"}}]}""")
        val row = client(f, Sessions("trs_current")).toolkits("gmail").single()
        assertEquals("connected", row.connectionStatus)
        assertEquals("gmail", f.calls.single().url.queryParameter("toolkits"))
        assertFalse(row.toString().contains("coup_fixture"))
        assertFalse(row.toString().contains("internal.example.test"))
    }
    @Test fun liveShapeWithUppercaseSearchToolkitMatchesLowercaseConnectedCatalog() = kotlinx.coroutines.runBlocking {
        val f = Fake()
        val c = client(f, Sessions("trs_current"))
        f.reply(200, """{"items":[{"slug":"gmail","enabled":true,"is_no_auth":false,
            "connected_account":{"status":"ACTIVE"}}]}""")
        val schemas = JSONObject()
        for (slug in listOf("GMAIL_FETCH_EMAILS", "GMAIL_FETCH_MESSAGE_BY_MESSAGE_ID", "GMAIL_LIST_LABELS",
            "GMAIL_BATCH_MODIFY_MESSAGES", "COMPOSIO_REMOTE_WORKBENCH", "GOOGLEDRIVE_ADD_FILE_SHARING_PREFERENCE")) {
            val toolkit = if (slug.startsWith("GOOGLEDRIVE")) "GOOGLEDRIVE" else "GMAIL"
            val row = JSONObject().put("toolkit", toolkit).put("tool_slug", slug)
            if (slug != "GMAIL_BATCH_MODIFY_MESSAGES") row.put("input_schema", JSONObject().put("type", "object"))
            schemas.put(slug, row)
        }
        f.reply(200, JSONObject().put("success", true).put("error", JSONObject.NULL)
            .put("tool_schemas", schemas).toString())
        val module = ComposioModule({ true }, c::search, { c.toolkits() }, { error("must not create a link") },
            { "اقرأ أحدث الرسائل في Gmail" },
            toolkitStatus = { slug -> c.toolkits(slug).singleOrNull { it.slug == slug } })
        val search = module.tools.single { it.definition.name == "composio_search" }
        val result = JSONObject(search.execute(JSONObject().put("use_case", "read the latest emails from Gmail inbox")
            .put("toolkit", "gmail")))
        assertEquals("connected", result.getString("connection_status"))
        val tools = result.getJSONArray("tools")
        assertEquals(setOf("GMAIL_FETCH_EMAILS", "GMAIL_FETCH_MESSAGE_BY_MESSAGE_ID", "GMAIL_LIST_LABELS"),
            (0 until tools.length()).map { tools.getJSONObject(it).getString("tool_slug") }.toSet())
        for (i in 0 until tools.length()) {
            assertEquals("gmail", tools.getJSONObject(i).getString("toolkit"))
            assertTrue(tools.getJSONObject(i).getBoolean("connected"))
        }
        assertEquals(listOf("GET", "POST"), f.calls.map { it.method })
        assertEquals("gmail", f.calls.first().url.queryParameter("toolkits"))
        assertEquals(listOf("toolkits", "search"), f.calls.map { it.url.pathSegments.last() })
    }

    @Test fun providerActiveAccountIdIsBoundToReadDispatch() {
        val f = Fake(); val c = client(f, Sessions("trs_current"))
        f.reply(200, """{"slug":"GMAIL_FETCH_EMAILS","version":"v1","toolkit":{"slug":"gmail"},"tags":["readOnlyHint"]}""")
        f.reply(200, """{"slug":"gmail","enabled":true,"type":"native","toolkit_type":"api","meta":{"categories":[{"slug":"email"}]}}""")
        f.reply(200, """{"items":[
            {"id":"ca_active","user_id":"owner","status":"ACTIVE","is_disabled":false,"toolkit":{"slug":"gmail"}},
            {"id":"ca_disabled","user_id":"owner","status":"ACTIVE","is_disabled":true,"toolkit":{"slug":"gmail"}},
            {"id":"ca_other","user_id":"other","status":"ACTIVE","is_disabled":false,"toolkit":{"slug":"gmail"}},
            {"id":"ca_revoked","user_id":"owner","status":"REVOKED","is_disabled":false,"toolkit":{"slug":"gmail"}}
        ]}""")
        f.reply(200, """{"config":{"workbench":{"enable":false,"tool_execution_enabled":false,"proxy_execution_enabled":false},"multi_account":{"enable":true,"require_explicit_selection":true}}}""")
        val review = c.review("GMAIL_FETCH_EMAILS")
        assertEquals(ComposioGate.Tier.READ_ONLY, review.tier)
        assertEquals(listOf("ca_active"), review.accounts.map { it.id })
        failure(ComposioError.PROVIDER) { c.execute(review, "ca_other", JSONObject()) }
        assertEquals(4, f.calls.size)
        f.reply(200, """{"result_type":"completed","data":{"messages":[],"nextPageToken":null,"resultSizeEstimate":0},"error":null}""")
        val read = c.execute(review, "ca_active", JSONObject().put("max_results", 1))
        assertEquals("completed", read.resultType)
        assertEquals(0, read.data!!.getJSONArray("messages").length())
        assertFalse(read.data!!.has("successful"))
        assertEquals(0, read.data!!.getInt("resultSizeEstimate"))
        assertEquals("ca_active", f.body(4).getString("account"))
        assertEquals(1, f.body(4).getJSONObject("arguments").getInt("max_results"))
        assertEquals(1, f.calls.count { it.url.pathSegments.last() == "execute" })
    }
    @Test fun auditConnectorCannotCreateOrReplaceTheOwnersSession() {
        val absent = Fake()
        failure(ComposioError.NOT_FOUND) { client(absent).review("GMAIL_FETCH_EMAILS", allowSessionChanges = false) }
        assertTrue(absent.calls.isEmpty())

        val f = Fake()
        val saved = Sessions("trs_owner")
        f.reply(200, """{"slug":"GMAIL_FETCH_EMAILS","version":"v1","toolkit":{"slug":"gmail"},"tags":["readOnlyHint"]}""")
        f.reply(200, """{"slug":"gmail","enabled":true,"type":"native","toolkit_type":"api"}""")
        f.reply(200, """{"items":[{"id":"ca_active","user_id":"owner","status":"ACTIVE","is_disabled":false,"toolkit":{"slug":"gmail"}}]}""")
        f.reply(404, "{}")
        failure(ComposioError.NOT_FOUND) { client(f, saved).review("GMAIL_FETCH_EMAILS", allowSessionChanges = false) }
        assertEquals(listOf("GET", "GET", "GET", "GET"), f.calls.map { it.method })
        assertEquals("trs_owner", saved.value)
    }

    private fun reviewWithout(active: String, all: String): ComposioFailure {
        val f = Fake()
        f.reply(200, """{"slug":"DOC_READ","name":"Read","version":"v1","toolkit":{"slug":"docs"},"tags":["readOnlyHint"]}""")
        f.reply(200, """{"slug":"docs","enabled":true,"type":"native","toolkit_type":"api"}""")
        f.reply(200, """{"items":[$active]}""")
        f.reply(if (all == "down") 500 else 200, """{"items":[$all]}""")
        val e = assertThrows(ComposioFailure::class.java) { client(f, Sessions("trs_a")).review("DOC_READ") }
        assertTrue("nothing was sent to the app", f.calls.none { it.url.pathSegments.last() == "execute" })
        return e
    }
    private fun account(status: String, user: String = "owner", kit: String = "docs") =
        """{"id":"ca_1","user_id":"$user","status":"$status","is_disabled":false,"toolkit":{"slug":"$kit"}}"""

    @Test fun anEndedLinkIsSaidAndAnUnansweredQuestionClaimsNothing() {
        assertEquals(ComposioError.CONNECTION_EXPIRED, reviewWithout("", account("EXPIRED")).code)
        assertEquals(ComposioError.CONNECTION_REVOKED, reviewWithout("", account("REVOKED")).code)
        assertEquals(ComposioError.NOT_FOUND, reviewWithout("", "").code)
        assertEquals("another person's account", ComposioError.NOT_FOUND,
            reviewWithout("", account("EXPIRED", "other")).code)
        assertEquals("another app", ComposioError.NOT_FOUND, reviewWithout("", account("EXPIRED", kit = "mail")).code)
        assertEquals(ComposioError.NOT_FOUND, reviewWithout("", "down").code)
    }
}
