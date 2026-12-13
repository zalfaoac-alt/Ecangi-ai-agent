package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AuditExecutorTest {
    @Test fun fixtureExecutorWillNotEnterCoreWhenItsOriginIsMissingOrReplaced() = runBlocking {
        val fixture = AuditExecutor.fixture(listOf(ModelTurn("fixture reply")), emptyList(), emptyMap())
        val missing = runCatching { fixture.runBound("fixture") }.exceptionOrNull()
        assertEquals(SelfCheckBoundary.BLOCKED, (missing as ProviderFailure.Unavailable).text)
        val replaced = runCatching {
            withContext(SelfCheckBoundary.Session()) { fixture.runBound("fixture") }
        }.exceptionOrNull()
        assertEquals(SelfCheckBoundary.BLOCKED, (replaced as ProviderFailure.Unavailable).text)
        assertEquals("fixture reply", fixture.runFixture("fixture").text)
    }

    @Test fun sameRealCoreAllowsArithmeticAndBlocksAllEffectRoutesEvenWhenDeclaredReadOnly() = runBlocking {
        val denied = listOf("save_to_file", "task_start", "schedule_daily", "set_alarm", "screen_tap", "composio_execute")
        val called = mutableListOf<String>()
        val tools = denied.map { name ->
            object : NativeTool {
                override val definition = ToolDefinition(name, "fixture", JSONObject())
                override suspend fun execute(arguments: JSONObject): String {
                    called += name
                    return """{"success":true}"""
                }
            }
        } + ArithmeticNativeTool()
        val attempts = denied.map { NativeToolCall(it, it, "{}") } +
            NativeToolCall("math", "arithmetic", """{"operation":"multiply","a":17,"b":21}""")
        val fixture = AuditExecutor.fixture(listOf(ModelTurn(null, attempts), ModelTurn("Done.")),
            tools, tools.associate { it.definition.name to ToolPermission.READ_ONLY })
        val answer = fixture.runFixture("fixture")
        assertTrue(called.isEmpty())
        for (tool in denied) {
            val observation = answer.toolResults.single { it.name == tool }
            assertFalse(observation.success)
            assertEquals(SelfCheckBoundary.BLOCKED, observation.output)
        }
        assertEquals(357, JSONObject(answer.toolResults.single { it.name == "arithmetic" }.output).getInt("result"))
    }
    @Test fun stoppedAuditCannotStartEvenItsScriptedProvider() = runBlocking {
        val stopped = org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped
        val previous = stopped.getAndSet(true)
        try {
            val fixture = AuditExecutor.fixture(emptyList(), emptyList(), emptyMap())
            val error = runCatching { fixture.runFixture("fixture") }.exceptionOrNull()
            assertEquals("STOPPED_BY_OWNER", (error as ProviderFailure.Unavailable).text)
        } finally { stopped.set(previous) }
    }
}
