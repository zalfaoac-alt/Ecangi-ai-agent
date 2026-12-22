package org.ecangi.agent.iaaa.orchestra

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.ecangi.agent.iaaa.composio.ComposioClient
import org.ecangi.agent.iaaa.composio.ComposioModule
import org.ecangi.agent.iaaa.composio.ComposioSessionStore
import org.ecangi.agent.iaaa.mcp.McpStore
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.request
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.step
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** DTO-06: the real client, fence and module registry over a scripted HTTP layer that can be held in the middle. */
class LiveRevocationTest {
    private val dir = Files.createTempDirectory("revocation").toFile()
    private val registry = ModuleRegistry(File(dir, "state.json"), ModuleAuditLog(File(dir, "audit.jsonl"))).also {
        it.register(ComposioModule({ true }, { emptyList() }, { emptyList() }, { "" }, { "owner" }))
        it.setEnabled(ComposioModule.ID, true, confirmed = true)
    }
    private val sent = CopyOnWriteArrayList<String>()
    private val calls = CopyOnWriteArrayList<Call>()
    private var holdAt = ""
    private var searchCode = 200
    private val reached = CountDownLatch(1)
    private val release = CountDownLatch(1)

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val last = chain.request().url.pathSegments.last()
        sent += last; calls += chain.call()
        if (last == holdAt) {
            reached.countDown()
            // A blocked socket does not notice an interrupted thread either.
            var open = false
            while (!open) open = runCatching { release.await(10, TimeUnit.SECONDS) }.getOrDefault(false)
        }
        val (code, body) = when (last) {
            "toolkits" -> 200 to """{"items":[{"slug":"deepl","enabled":true,"is_no_auth":false,
                "connected_account":{"status":"ACTIVE"}}]}"""
            "search" -> searchCode to """{"success":true,"error":null,"tool_schemas":{"DEEPL_TRANSLATE":{
                "toolkit":"deepl","tool_slug":"DEEPL_TRANSLATE","description":"Translate text",
                "input_schema":{"type":"object"}}}}"""
            else -> 200 to "{}"
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("Fixture")
            .body(body.toResponseBody()).build()
    }.build()
    private val client = ComposioClient({ "synthetic-fixture" }, object : ComposioSessionStore {
        private var id: String? = "trs_fixture"
        override fun read() = id
        override fun write(id: String?) { this.id = id }
    }, http)
    private val scout = ToolScout(LivePorts({ client }, McpStore(File(dir, "mcp.json")), registry),
        ToolPicker(OrchestraFixtures.experience()))
    private val task = request(step("translate text"))

    /** Holds the request [at], runs [then], lets it go, and returns the result with what was sent after [then]. */
    private fun interrupted(at: String, then: (Deferred<ToolScout.Result>) -> Unit) = runBlocking {
        withTimeout(20_000) {
            holdAt = at
            val search = async(Dispatchers.Default) { scout.look(task) }
            assertTrue(reached.await(10, TimeUnit.SECONDS))
            val before = sent.size
            then(search)
            release.countDown()
            val result = runCatching { search.await() }
            result to sent.drop(before)
        }
    }

    private fun offAndOn() {
        registry.setEnabled(ComposioModule.ID, false)
        registry.setEnabled(ComposioModule.ID, true, confirmed = true)
    }

    @Test fun undisturbedItFindsTheTool() {
        val result = runBlocking { scout.look(task) }
        assertEquals("composio:DEEPL_TRANSLATE", result.picks.single().single().option.key)
        assertEquals(listOf("toolkits", "search"), sent.toList())
    }

    @Test fun aQuickOffAndOnDuringTheAppListSendsNoFurtherRequestAndProposesNothing() {
        val (result, after) = interrupted("toolkits") { offAndOn() }
        assertTrue("$after", after.isEmpty()); assertTrue(calls.first().isCanceled())
        assertTrue(result.getOrThrow().picks.single().isEmpty())
        assertEquals(Coverage.OFF, result.getOrThrow().coverage.gaps(0)[ToolScout.COMPOSIO])
    }

    @Test fun anAnswerThatArrivesAfterTheSwitchOffIsNotProposed() {
        val (result, after) = interrupted("search") { offAndOn() }
        assertTrue(after.isEmpty()); assertTrue(result.getOrThrow().picks.single().isEmpty())
    }

    @Test fun aLostSessionIsNotRecreatedAfterTheSwitchOff() {
        searchCode = 404
        val (result, after) = interrupted("search") { offAndOn() }
        assertTrue("no new session and no repeat: $after", after.isEmpty())
        assertTrue(result.getOrThrow().picks.single().isEmpty())
    }

    @Test fun theOwnersStopClosesTheConnectionAndAQuickResumeDoesNotReviveTheSearch() {
        val listener = registry.followOwnerStop()
        try {
            val (result, after) = interrupted("toolkits") { ScreenPolicy.stopAll(); ScreenPolicy.resume() }
            assertTrue(calls.first().isCanceled()); assertTrue(after.isEmpty())
            assertTrue(result.getOrThrow().picks.single().isEmpty())
        } finally {
            ScreenPolicy.removeStopListener(listener); ScreenPolicy.resume()
        }
    }

    @Test fun aCancelledRequestClosesItsConnectionItself() {
        val (result, after) = interrupted("toolkits") { search ->
            search.cancel()
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (!calls.first().isCanceled() && System.nanoTime() < end) Thread.sleep(5)
            assertTrue(calls.first().isCanceled())
        }
        assertTrue(result.isFailure); assertTrue(after.isEmpty())
    }
}
