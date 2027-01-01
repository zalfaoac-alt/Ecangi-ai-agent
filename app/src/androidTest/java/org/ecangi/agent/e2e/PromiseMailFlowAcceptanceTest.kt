package org.ecangi.agent.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.components.PromisesPresentation
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.composio.ComposioClient
import org.ecangi.agent.iaaa.composio.ComposioExecutionTool
import org.ecangi.agent.iaaa.composio.ComposioRun
import org.ecangi.agent.iaaa.composio.ComposioSessionStore
import org.ecangi.agent.iaaa.composio.GmailReadSummary
import org.ecangi.agent.iaaa.composio.GmailTools
import org.ecangi.agent.iaaa.composio.PromiseGmailRun
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseScan
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Uses the registered Gmail gateway and Android's real local promise store, but consumes all HTTP in-process. */
@RunWith(AndroidJUnit4::class)
class PromiseMailFlowAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    @Test fun approvedSyntheticGmailFlowsThroughEncryptedStoreToBothDrawerCards() {
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        val fixture = OfflinePromiseMailbox()
        val app = compose.activity.applicationContext
        val store = PromiseStore(app.filesDir)
        val gateway = GmailTools(ComposioExecutionTool({ fixture.client }, app.noBackupFilesDir))
        val collected = runBlocking {
            val workflow = PhoneIntents.Owner("Scan fixture Gmail") + ComposioRun(SessionToolApproval()) +
                PromiseGmailRun {}
            withContext(workflow) {
                PromiseScan.collect(
                    { query -> gateway.promisePage(query, 10, null) },
                    { thread -> gateway.thread.execute(JSONObject().put("thread_id", thread)) },
                    { prompt -> fixture.extract(prompt) },
                    now = 1,
                    access = PromiseScan.CollectionAccess(nextPage = { query, cursor ->
                        gateway.promisePage(query, 10, cursor)
                    })
                )
            }
        }
        // A masked code makes coverage partial, but cannot invalidate other grounded sentences.
        assertTrue(collected.partial)
        assertEquals(1, fixture.extractions)
        assertEquals(3, fixture.dispatches.size)
        assertTrue(fixture.dispatches.all { it.getString("account") == OfflinePromiseMailbox.ACCOUNT })
        assertEquals(2, store.mergeScan(collected.records, collected.sourceAccount, collected.reviewed))
        assertEquals(0, store.mergeScan(collected.records, collected.sourceAccount, collected.reviewed))
        val byKind = PromiseStore(app.filesDir).load().filter { it.sourceThreadId == fixture.thread }
            .associateBy { it.kind }
        assertEquals(PromiseKind.entries.toSet(), byKind.keys)
        val sent = byKind.getValue(PromiseKind.OWED_BY_OWNER)
        val received = byKind.getValue(PromiseKind.OWED_TO_OWNER)
        assertEquals(fixture.sentId, sent.sourceMessageId)
        assertEquals(fixture.receivedId, received.sourceMessageId)

        compose.onNodeWithTag("eagle-menu").performClick()
        compose.onNodeWithTag("drawer-promises").performScrollTo().performClick()
        compose.waitUntil(5_000L) {
            compose.onAllNodes(hasTestTag("promises-loaded")).fetchSemanticsNodes().isNotEmpty()
        }
        val scopes = PromisesPresentation.scopes(store.load())
        val scope = checkNotNull(sent.sourceAccount)
        if (scope != scopes.first()) {
            val label = app.getString(R.string.promises_mail_account, PromisesPresentation.scopeSuffix(scope, scopes))
            compose.onNodeWithTag("promises-account-scope").performClick()
            compose.onNodeWithText(label).performClick()
        }
        val list = compose.onNodeWithTag("promises-list")
        list.performScrollToKey(sent.id)
        compose.onNodeWithTag("promise-${sent.id}").assertIsDisplayed()
        compose.onNodeWithTag("promise-evidence-${sent.id}").assertTextContains(sent.evidenceQuote, substring = true)
        compose.onNodeWithTag("promise-done-${sent.id}").performClick()
        compose.waitUntil(5_000L) { store.load().single { it.id == sent.id }.status == PromiseStatus.DONE }
        list.performScrollToKey(received.id)
        compose.onNodeWithTag("promise-${received.id}").assertIsDisplayed()
        compose.onNodeWithTag("promise-evidence-${received.id}")
            .assertTextContains(received.evidenceQuote, substring = true)
        assertEquals(PromiseStatus.OPEN, store.load().single { it.id == received.id }.status)
    }
}

internal class OfflinePromiseMailbox {
    private val marker = UUID.randomUUID().toString().replace("-", "")
    val thread = "thread_$marker"
    val sentId = "sent_$marker"
    val receivedId = "received_$marker"
    private val sentQuote = "I will send the draft."
    private val receivedQuote = "I will send the list."
    private val verificationCode = "Verification code: ١2٣4."
    val dispatches = mutableListOf<JSONObject>()
    var extractions = 0
        private set
    var connectionChecks = 0
        private set

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val path = request.url.pathSegments
        val body = when {
            "tools" in path -> JSONObject()
                .put("slug", path.last()).put("name", "Synthetic Gmail read").put("version", "fixture_v1")
                .put("toolkit", JSONObject().put("slug", "gmail"))
                .put("tags", JSONArray(listOf("readOnlyHint")))
                .put("instant", JSONObject().put("supported", false))
            path.last() == "toolkits" -> {
                check(request.url.queryParameter("toolkits") == "gmail")
                connectionChecks++
                JSONObject().put("items", JSONArray().put(JSONObject().put("slug", "gmail")
                    .put("enabled", true).put("connected_account", JSONObject().put("status", "ACTIVE"))))
            }
            "toolkits" in path -> JSONObject()
                .put("slug", "gmail").put("enabled", true).put("type", "native").put("toolkit_type", "api")
                .put("meta", JSONObject().put("categories", JSONArray().put(JSONObject().put("slug", "email"))))
            path.last() == "connected_accounts" -> JSONObject().put("items", JSONArray().put(JSONObject()
                .put("id", ACCOUNT).put("user_id", "owner").put("status", "ACTIVE")
                .put("is_disabled", false).put("toolkit", JSONObject().put("slug", "gmail"))))
            path.last() == "trs_fixture" -> JSONObject().put("config", JSONObject()
                .put("workbench", JSONObject()
                    .put("enable", false).put("tool_execution_enabled", false).put("proxy_execution_enabled", false))
                .put("multi_account", JSONObject().put("enable", true).put("require_explicit_selection", true)))
            path.last() == "execute" -> nextRead(request.body!!.let { body ->
                JSONObject(Buffer().apply { body.writeTo(this) }.readUtf8())
            })
            else -> error("Unsanctioned synthetic route")
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
            .message("Synthetic").body(body.toString().toResponseBody()).build()
    }.build()
    val client = ComposioClient({ "synthetic" }, object : ComposioSessionStore {
        override fun read() = "trs_fixture"
        override fun write(id: String?) = error("Do not modify the fixture session")
    }, http)

    private fun nextRead(input: JSONObject): JSONObject {
        dispatches += input
        val sent = message(sentId, "$sentQuote\n\n$verificationCode", "owner", "peer")
        val received = message(receivedId, receivedQuote, "peer", "owner")
        val arguments = input.getJSONObject("arguments")
        val data = when (input.getString("tool_slug")) {
            GmailReadSummary.THREAD_SLUG -> {
                check(arguments.getString("thread_id") == thread)
                JSONObject().put("id", thread).put("messages", JSONArray(listOf(sent, received)))
            }
            GmailReadSummary.SLUG -> {
                val query = arguments.getString("query")
                check(query == "in:sent" || query == "-in:sent -in:drafts -in:spam -in:trash")
                JSONObject().put("messages", JSONArray().put(if (query == "in:sent") sent else received))
            }
            else -> error("Do not execute a non-read Gmail tool")
        }
        return JSONObject().put("result_type", "completed").put("data", data)
    }

    private fun message(id: String, body: String, from: String, to: String) = JSONObject()
        .put("id", id).put("threadId", thread).put("messageText", body)
        .put("from", "$from@example.test").put("to", "$to@example.test")

    fun extract(prompt: String): String {
        extractions++
        assertTrue(prompt.contains(sentQuote) && prompt.contains(receivedQuote))
        assertFalse(prompt.contains("١2٣4"))
        assertFalse(prompt.contains("@example.test"))
        fun row(id: String, quote: String) = JSONObject().put("sourceMessageId", id).put("what", quote)
            .put("due", JSONObject.NULL).put("evidenceQuote", quote)
        return JSONObject().put("promises", JSONArray().put(row(sentId, sentQuote))
            .put(row(receivedId, receivedQuote))).toString()
    }

    companion object {
        const val ACCOUNT = "coup_promises_instrumented"
    }
}
