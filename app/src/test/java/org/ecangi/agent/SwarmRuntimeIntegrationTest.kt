package org.ecangi.agent

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Integration proof: actual AgentRuntime entrypoint invokes the three roles before reasoning. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SwarmRuntimeIntegrationTest {
    @Test fun simpleGreetingBypassesSwarmButUsesReasoningLoop() = runBlocking {
        var inferenceCalls = 0
        val transport = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                inferenceCalls++
                return """{"type":"final","answer":"Hello"}"""
            }
        }
        val runtime = AgentRuntime(transport = transport, tools = AgentToolRegistry(emptyList()),
            swarmFactory = { error("Fast path must not instantiate swarm") })
        val result = runtime.execute("test-key", "Hello")
        assertTrue(result.succeeded)
        assertEquals("Hello", result.answer)
        assertEquals(1, inferenceCalls)
    }

    @Test fun submittedMessageTraversesAllRolesBeforeFinalReasoning() = runBlocking {
        val order = mutableListOf<String>()
        val transport = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                order.add("reasoning")
                assertTrue(turns.toString().contains("swarm analysis"))
                return """{"type":"final","answer":"Verified output"}"""
            }
        }
        fun role(name: String, response: String) = object : AgentRole {
            override val roleName = name
            override suspend fun execute(context: SwarmContext): String {
                order.add(name)
                when (name) {
                    "Analyzer" -> assertEquals("research", context.research)
                    "Writer" -> assertEquals("analysis", context.analysis)
                }
                return response
            }
        }
        val runtime = AgentRuntime(
            transport = transport,
            tools = AgentToolRegistry(emptyList()),
            swarmFactory = { SwarmCoordinator(role("Researcher", "research"), role("Analyzer", "analysis"), role("Writer", "draft")) }
        )
        val result = runtime.execute("test-key", "Research the status of the project")
        assertTrue(result.succeeded)
        assertEquals("Verified output", result.answer)
        assertEquals(listOf("Researcher", "Analyzer", "Writer", "reasoning"), order)
    }
}
