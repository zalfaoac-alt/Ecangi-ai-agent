package org.ecangi.agent.iaaa.composio

import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseScan
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** No real credentials or network: the interceptor consumes every request. */
class PromiseGmailGatewayTest {
    private class Fixture {
        var accounts = listOf("coup_first")
        var active = true
        var afterSessionReview: () -> Unit = {}
        val dispatches = mutableListOf<JSONObject>()
        val requests = mutableListOf<String>()
        var providerData: (JSONObject) -> JSONObject = {
            JSONObject().put("messages", JSONArray()).put("nextPageToken", "cursor-fixture")
        }
        private val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.pathSegments
            requests += path.last()
            val body = when {
                "tools" in path -> JSONObject()
                    .put("slug", path.last()).put("name", "Fixture read").put("version", "fixture_v1")
                    .put("toolkit", JSONObject().put("slug", "gmail"))
                    .put("tags", JSONArray(listOf("readOnlyHint")))
                    .put("instant", JSONObject().put("supported", false))
                "toolkits" in path -> JSONObject()
                    .put("slug", "gmail").put("enabled", true).put("type", "native").put("toolkit_type", "api")
                    .put("meta", JSONObject().put("categories", JSONArray().put(JSONObject().put("slug", "email"))))
                path.last() == "connected_accounts" -> JSONObject().put("items", JSONArray(accounts.map {
                    JSONObject().put("id", it).put("user_id", "owner").put("status", "ACTIVE")
                        .put("is_disabled", false).put("toolkit", JSONObject().put("slug", "gmail"))
                }))
                path.last() == "trs_fixture" -> {
                    afterSessionReview()
                    JSONObject().put("config", JSONObject()
                        .put("workbench", JSONObject().put("enable", false)
                            .put("tool_execution_enabled", false).put("proxy_execution_enabled", false))
                        .put("multi_account", JSONObject().put("enable", true).put("require_explicit_selection", true)))
                }
                path.last() == "execute" -> {
                    val input = JSONObject(Buffer().apply { request.body!!.writeTo(this) }.readUtf8())
                    dispatches += input
                    JSONObject().put("result_type", "completed").put("data", providerData(input))
                }
                else -> error("Unexpected fixture request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("Fixture").body(body.toString().toResponseBody()).build()
        }.build()
        val client = ComposioClient({ "synthetic" }, object : ComposioSessionStore {
            override fun read() = "trs_fixture"
            override fun write(id: String?) = Unit
        }, http)
        val authority = PromiseGmailRun { if (!active) throw CancellationException("Test revoked") }
    }

    @Test fun authorizedContinuationUsesPinnedAccountAndNeverFallsThroughToReplacement() = runBlocking {
        val fixture = Fixture()
        val root = Files.createTempDirectory("promise-gmail-gateway").toFile()
        try {
            val approval = SessionToolApproval()
            val gmail = GmailTools(ComposioExecutionTool({ fixture.client }, root))
            withContext(PhoneIntents.Owner("Scan Gmail") + ComposioRun(approval) + fixture.authority) {
                val initial = JSONObject(gmail.promisePage("in:sent", 10, null))
                assertTrue(initial.getBoolean("success"))
                val cursor = initial.getJSONObject("data").getString("promise_next_page")
                assertTrue(JSONObject(gmail.promisePage("in:sent", 10, cursor)).getBoolean("success"))
                assertEquals(listOf("coup_first", "coup_first"), fixture.dispatches.map { it.getString("account") })
                assertEquals(cursor, fixture.dispatches.last().getJSONObject("arguments").getString("page_token"))
                fixture.accounts = listOf("coup_replacement")
                assertFalse(JSONObject(gmail.promisePage("in:sent", 10, "cursor-next")).getBoolean("success"))
                assertEquals(2, fixture.dispatches.size)
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun approvedReadProjectsMaskedEvidenceAndPersistsBothPromiseDirections() = runBlocking {
        val fixture = Fixture()
        val root = Files.createTempDirectory("promise-gmail-chain").toFile()
        try {
            val fromOwner = "I will send the draft."
            val fromPeer = "I will send the report."
            fun message(id: String, body: String, from: String, to: String) = JSONObject()
                .put("id", id).put("threadId", "thread_fixture")
                .put("messageText", body).put("from", from).put("to", to)
            val sent = message("message_sent", "$fromOwner\n\nVerification code: ١2٣4.",
                "owner@example.test", "peer@example.test")
            val received = message("message_received", fromPeer, "peer@example.test", "owner@example.test")
            fixture.providerData = { input ->
                if (input.getString("tool_slug") == GmailReadSummary.THREAD_SLUG) {
                    JSONObject().put("id", "thread_fixture").put("messages", JSONArray(listOf(sent, received)))
                } else {
                    val query = input.getJSONObject("arguments").getString("query")
                    JSONObject().put("messages", JSONArray().put(if (query == "in:sent") sent else received))
                }
            }
            val gmail = GmailTools(ComposioExecutionTool({ fixture.client }, root))
            val scope = PhoneIntents.Owner("Scan Gmail") + ComposioRun(SessionToolApproval()) + fixture.authority
            val collected = withContext(scope) {
                PromiseScan.collect(
                    { gmail.promisePage(it, 10, null) },
                    { gmail.thread.execute(JSONObject().put("thread_id", it)) },
                    { prompt ->
                        assertFalse(prompt.contains("١2٣4"))
                        assertFalse(prompt.contains("owner@example.test"))
                        """{"promises":[
                            {"sourceMessageId":"message_sent","what":"$fromOwner","due":null,
                             "evidenceQuote":"$fromOwner"},
                            {"sourceMessageId":"message_received","what":"$fromPeer","due":null,
                             "evidenceQuote":"$fromPeer"}
                        ]}"""
                    }, 10, PromiseScan.CollectionAccess(nextPage = { query, cursor ->
                        gmail.promisePage(query, 10, cursor) })
                )
            }
            val store = PromiseStore(root)
            assertEquals(2, store.mergeScan(collected.records, collected.sourceAccount, collected.reviewed))
            assertEquals(PromiseKind.entries.toSet(), PromiseStore(root).load().map { it.kind }.toSet())
            assertEquals(setOf(fromOwner, fromPeer), store.load().map { it.evidenceQuote }.toSet())
            assertEquals(3, fixture.dispatches.size)
            assertTrue(fixture.dispatches.all { it.getString("account") == "coup_first" })
        } finally { root.deleteRecursively() }
    }

    @Test fun revokedDuringCatalogAndBeforeAdmissionMakesZeroUnauthorizedRequests() = runBlocking {
        val fixture = Fixture()
        val root = Files.createTempDirectory("promise-gmail-revoke").toFile()
        try {
            val gmail = GmailTools(ComposioExecutionTool({ fixture.client }, root))
            val scope = PhoneIntents.Owner("Scan Gmail") + ComposioRun(SessionToolApproval()) + fixture.authority
            fixture.afterSessionReview = { fixture.active = false }
            val mid = runCatching { withContext(scope) { gmail.promisePage("in:sent", 10, null) } }.exceptionOrNull()
            assertTrue(mid is CancellationException)
            assertTrue(fixture.dispatches.isEmpty())
            val n = fixture.requests.size
            val stale = runCatching { withContext(scope) { gmail.promisePage("in:sent", 10, null) } }.exceptionOrNull()
            assertTrue(stale is CancellationException)
            assertEquals(n, fixture.requests.size)
        } finally { root.deleteRecursively() }
    }

    @Test fun oldLeaseCannotDispatchAfterRegistryDisableAndReenableButNewLeaseCan() = runBlocking {
        val fixture = Fixture()
        val root = Files.createTempDirectory("promise-gmail-epoch").toFile()
        try {
            val registry = ModuleRegistry(root.resolve("states.json"), ModuleAuditLog(root.resolve("audit.jsonl")))
            val module = object : AgentModule {
                override val id = "gmail-fixture"
                override val name = "Gmail fixture"
                override val description = "Test only"
                override val risk = ModuleRisk.LOW
                override val androidPermissions = emptyList<String>()
                override val tools = emptyList<NativeTool>()
                override val toolPermissions = emptyMap<String, ToolPermission>()
                override fun start() = Unit
                override fun stop() = Unit
            }
            registry.register(module)
            assertTrue(registry.setEnabled(module.id, true))
            val gateway = GmailTools(ComposioExecutionTool({ fixture.client }, root))
            fun scope(): kotlin.coroutines.CoroutineContext {
                val admitted = requireNotNull(registry.operationGeneration(module.id))
                return PhoneIntents.Owner("Scan Gmail") + ComposioRun(SessionToolApproval()) + PromiseGmailRun {
                    if (registry.operationGeneration(module.id) != admitted) throw CancellationException("Revoked")
                }
            }
            val old = scope()
            fixture.afterSessionReview = {
                assertTrue(registry.setEnabled(module.id, false))
                assertTrue(registry.setEnabled(module.id, true))
            }
            val result = runCatching { withContext(old) { gateway.promisePage("in:sent", 10, null) } }
            assertTrue(result.exceptionOrNull() is CancellationException)
            assertTrue(fixture.dispatches.isEmpty())
            fixture.afterSessionReview = {}
            val current = scope()
            assertTrue(withContext(current) {
                JSONObject(gateway.promisePage("in:sent", 10, null)).getBoolean("success")
            })
            registry.invalidateForStop()
            val afterStop = runCatching { withContext(current) { gateway.promisePage("in:inbox", 10, null) } }
            assertTrue(afterStop.exceptionOrNull() is CancellationException)
            assertEquals(1, fixture.dispatches.size)
        } finally { root.deleteRecursively() }
    }
    @Test fun olderCardDispatchWithNewRunStillPinsTheOriginalAccountBeforeAnyGmailRead() = runBlocking {
        val fixture = Fixture()
        val root = Files.createTempDirectory("promise-gmail-older").toFile()
        try {
            val gmail = GmailTools(ComposioExecutionTool({ fixture.client }, root))
            suspend fun older(account: String) = withContext(PhoneIntents.Owner("Scan older Gmail") +
                ComposioRun(SessionToolApproval()) + PromiseGmailRun {}.also { it.bind(account) }) {
                JSONObject(gmail.promisePage("in:sent", 10, "older-fixture"))
            }
            assertTrue(older("coup_first").getBoolean("success"))
            fixture.accounts = listOf("coup_replacement")
            assertFalse(older("coup_first").getBoolean("success"))
            assertEquals(1, fixture.dispatches.size)
            val request = fixture.dispatches.single()
            assertEquals("coup_first", request.getString("account"))
            assertEquals("older-fixture", request.getJSONObject("arguments").getString("page_token"))
        } finally { root.deleteRecursively() }
    }

    @Test fun radarAndPromisesKeepIndependentAccountsAndStopFencesThroughSharedExecution() = runBlocking {
        val fixture = Fixture()
        val root = Files.createTempDirectory("shared-gmail-fences").toFile()
        try {
            val gmail = GmailTools(ComposioExecutionTool({ fixture.client }, root))
            var radarActive = true
            val radar = org.ecangi.agent.iaaa.radar.RadarGmailReadScope { radarActive }
            val radarContext = PhoneIntents.Owner("Scan opportunities") + ComposioRun(SessionToolApproval()) + radar
            val promiseContext = PhoneIntents.Owner("Scan commitments") + ComposioRun(SessionToolApproval()) +
                fixture.authority
            fun args(query: String) = JSONObject().put("max_results", 10).put("query", query)
            assertTrue(withContext(radarContext) { JSONObject(gmail.list.execute(args("jobs"))).getBoolean("success") })
            assertTrue(withContext(promiseContext) {
                JSONObject(gmail.promisePage("in:sent", 10, null)).getBoolean("success") })
            assertEquals("coup_first", radar.boundAccount())
            assertEquals("coup_first", fixture.authority.account)
            fixture.accounts = listOf("coup_replacement")
            assertFalse(withContext(radarContext) {
                JSONObject(gmail.list.execute(args("new jobs"))).getBoolean("success") })
            assertFalse(withContext(promiseContext) {
                JSONObject(gmail.promisePage("in:inbox", 10, null)).getBoolean("success") })
            assertEquals(2, fixture.dispatches.size)
            fixture.accounts = listOf("coup_first")
            fixture.afterSessionReview = { radarActive = false }
            val blocked = runCatching { withContext(radarContext) { gmail.list.execute(args("other jobs")) } }
            assertTrue(blocked.exceptionOrNull() is CancellationException)
            assertEquals(2, fixture.dispatches.size)
            fixture.afterSessionReview = {}
            assertTrue(withContext(promiseContext) {
                JSONObject(gmail.promisePage("in:inbox", 10, null)).getBoolean("success") })
            assertEquals(listOf("coup_first", "coup_first", "coup_first"),
                fixture.dispatches.map { it.getString("account") })
        } finally { root.deleteRecursively() }
    }
}
