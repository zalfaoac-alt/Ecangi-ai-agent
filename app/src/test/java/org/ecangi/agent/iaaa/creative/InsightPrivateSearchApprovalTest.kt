package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.composio.ComposioRun
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InsightPrivateSearchApprovalTest {
    private val sent = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val query = "Find a supplier near the historic viaduct"
    private fun web(limits: InsightConfig = InsightConfig(), network: suspend () -> Unit = {}): ToolWebResearch {
        val search = object : NativeTool {
            override val definition = ToolDefinition("web_search", "", JSONObject())
            override suspend fun execute(arguments: JSONObject): String {
                sent.add(arguments.getString("query"))
                network()
                return """{"results":[{"title":"T","url":"https://a.example","snippet":"s"}]}"""
            }
        }
        val read = object : NativeTool {
            override val definition = ToolDefinition("read_web_page", "", JSONObject())
            override suspend fun execute(arguments: JSONObject): String = error("unused")
        }
        return ToolWebResearch(search, read, limits = limits)
    }
    private fun approval(accept: (NativeToolCall, JSONObject) -> Boolean) = ComposioRun(object : ToolAuthorization {
        override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean = accept(call, arguments)
    })
    @After fun clearStop() = ScreenPolicy.resume(byOwner = true)

    @Test fun noConsentAndUnattendedRequestCannotSendPrivateQuery() = runBlocking {
        assertNull(web().searchPrivate(query))
        val allow = approval { _, _ -> error("unattended request cannot ask for approval") }
        withContext(allow) { assertNull(web().searchPrivate(query)) }
        withContext(PhoneIntents.Owner("Find strategies") + PhoneIntents.Unattended + allow) {
            assertNull(web().searchPrivate(query))
        }
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun exactConsentSendsOnlyThePreviewedQueryAndOrdinaryPublicSearchStillWorks() = runBlocking {
        val allow = approval { call, arguments ->
            assertEquals("web_search", call.name)
            assertEquals(arguments.toString(), call.arguments)
            assertEquals(query, arguments.getString("query"))
            true
        }
        withContext(PhoneIntents.Owner("Find strategies") + allow) {
            assertEquals("https://a.example", web().searchPrivate(query)!!.single().url)
        }
        assertEquals("https://a.example", web().search("Public query")!!.single().url)
        assertEquals(listOf(query, "Public query"), sent)
    }

    @Test fun denialMutationOrStopBeforeDispatchCannotSend() = runBlocking {
        withContext(PhoneIntents.Owner("Find strategies") + approval { _, _ -> false }) {
            val web = web()
            assertNull(web.searchPrivate(query))
            assertNull(web.searchPrivate("A second private query"))
        }
        withContext(PhoneIntents.Owner("Find strategies") + approval { _, args ->
            args.put("query", "Other data"); true
        }) { assertNull(web().searchPrivate(query)) }
        withContext(PhoneIntents.Owner("Find strategies") + approval { _, _ ->
            ScreenPolicy.stopAll(byOwner = true); true
        }) { assertNull(web().searchPrivate(query)) }
        assertEquals(emptyList<String>(), sent)
    }

    // ---- The real approval card and the real search path; only the network itself is a local stand-in. ----

    private val gate = SessionToolApproval()
    private fun owned() = PhoneIntents.Owner("Find strategies") + ComposioRun(gate)
    private suspend fun card() = withTimeout(5_000) { gate.pending.first { it != null } }!!

    @Test fun anUnansweredCardExpiresAndALateAnswerSendsNothing() = runBlocking {
        val web = web(InsightConfig(approvalWaitMs = 300L, callTimeoutMs = 10_000L))
        val asked = async(Dispatchers.Default + owned()) { web.searchPrivate(query) }
        val card = card()
        assertNull(withTimeout(5_000) { asked.await() })
        assertNull("the card is gone when its time is over", gate.pending.value)
        gate.decide(card.id, true)
        delay(100)
        assertEquals(emptyList<String>(), sent)
        withContext(owned()) { assertNull("he is away: not asked again", web.searchPrivate("Another one")) }
        assertNull(gate.pending.value)
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun aQuickApprovalDoesNotLengthenTheNetworkLimit() = runBlocking {
        val web = web(InsightConfig(approvalWaitMs = 60_000L, callTimeoutMs = 200L)) { delay(60_000) }
        val asked = async(Dispatchers.Default + owned()) { web.searchPrivate(query) }
        gate.decide(card().id, true)
        assertNull(withTimeout(10_000) { asked.await() })
        assertEquals(listOf(query), sent)
    }

    @Test fun aSlowApprovalLeavesTheSearchItsWholeTime() = runBlocking {
        val web = web(InsightConfig(approvalWaitMs = 10_000L, callTimeoutMs = 2_000L)) { delay(300) }
        val asked = async(Dispatchers.Default + owned()) { web.searchPrivate(query) }
        val card = card()
        delay(2_300)   // longer than the whole network limit
        gate.decide(card.id, true)
        assertEquals("https://a.example", withTimeout(10_000) { asked.await() }!!.single().url)
    }

    @Test fun denialAndStopOnTheOpenCardSendNothing() = runBlocking {
        val refused = web()
        val denied = async(Dispatchers.Default + owned()) { refused.searchPrivate(query) }
        gate.decide(card().id, false)
        assertNull(withTimeout(5_000) { denied.await() })
        val stopped = async(Dispatchers.Default + owned()) {
            runCatching { ScreenPolicy.stoppable { web().searchPrivate(query) } }.getOrNull()
        }
        card()
        ScreenPolicy.stopAll(byOwner = true)
        assertNull(withTimeout(5_000) { stopped.await() })
        assertNull(gate.pending.value)
        assertEquals(emptyList<String>(), sent)
    }
}
