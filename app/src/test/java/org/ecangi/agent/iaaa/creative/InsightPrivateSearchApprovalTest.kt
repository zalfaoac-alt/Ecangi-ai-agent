package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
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
    private val sent = mutableListOf<String>()
    private val query = "Find a supplier near the historic viaduct"
    private fun web(): ToolWebResearch {
        val search = object : NativeTool {
            override val definition = ToolDefinition("web_search", "", JSONObject())
            override suspend fun execute(arguments: JSONObject): String {
                sent.add(arguments.getString("query"))
                return """{"results":[{"title":"T","url":"https://a.example","snippet":"s"}]}"""
            }
        }
        val read = object : NativeTool {
            override val definition = ToolDefinition("read_web_page", "", JSONObject())
            override suspend fun execute(arguments: JSONObject): String = error("unused")
        }
        return ToolWebResearch(search, read)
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
}
