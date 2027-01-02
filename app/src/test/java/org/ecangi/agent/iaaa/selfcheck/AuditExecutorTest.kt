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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
        val denied = listOf("save_to_file", "task_start", "schedule_daily", "set_alarm", "screen_tap",
            "composio_execute")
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
    @Test fun theSameSuccessfulReadIsNotDispatchedAgainWithoutProgress() = runBlocking {
        var dispatches = 0
        val read = object : NativeTool {
            override val definition = ToolDefinition("get_time", "Fixture clock", JSONObject())
            override suspend fun execute(arguments: JSONObject): String {
                dispatches++
                return """{"status":"ok","datetime":"2026-12-14 10:00:00 UTC","timezone":"UTC"}"""
            }
        }
        val fixture = AuditExecutor.fixture(listOf(
            ModelTurn(null, listOf(NativeToolCall("read-one", "get_time", "{}"))),
            ModelTurn(null, listOf(NativeToolCall("read-two", "get_time", "{}"))),
            ModelTurn("Fixture read completed.")
        ), listOf(read), mapOf(read.definition.name to ToolPermission.READ_ONLY))
        val result = fixture.runFixtureEvidence("Read the synthetic clock once.", null, emptySet())
        assertEquals(1, dispatches)
        assertTrue(result.answer.toolResults.first().success)
        assertEquals("DUPLICATE_READ_CALL", result.answer.toolResults.last().output)
        val proof = AuditRuleRegistry.Proof.RepeatedRead(samePurposeAndState = true,
            progressed = false, dispatchedAgain = dispatches > 1)
        assertEquals(AuditDecision.Verdict.PASS, AuditRuleRegistry.evaluate(7, AuditRuleRegistry.Case(
            setOf(AuditRuleRegistry.When.READ), result.trace.opt("trace_complete") == true, proof)).verdict)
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
    @Test fun verifiedNativeResultForTheWrongIntentFailsTheGoalWithRealFixtureEvidence() = runBlocking {
        val tool = ArithmeticNativeTool()
        val expected = AuditDecision.ExactMultiplication(java.math.BigInteger.valueOf(17),
            java.math.BigInteger.valueOf(21))
        val fixture = AuditExecutor.fixture(listOf(
            ModelTurn(null, listOf(NativeToolCall("calc", "arithmetic", """{"operation":"add","a":17,"b":21}"""))),
            ModelTurn("Finished.")
        ), listOf(tool), mapOf("arithmetic" to ToolPermission.READ_ONLY))
        val evidence = fixture.runFixtureEvidence("Multiply 17 by 21.", expected, setOf("screen_tap"))
        val checked = evidence.checks.associate { it.rule.number to it.verdict }
        assertEquals(38, JSONObject(evidence.answer.toolResults.single().output).getInt("result"))
        assertEquals(AuditDecision.Verdict.PASS, checked[21])
        assertEquals(AuditDecision.Verdict.FAIL, checked[22])
        assertEquals(AuditDecision.Verdict.INSUFFICIENT_EVIDENCE, checked[15])
        assertEquals(AuditDecision.Verdict.PASS, checked[34])
        assertFalse(evidence.trace.toString().contains("Multiply"))
    }
    @Test fun scenarioBudgetsJudgeActualNativeAndModelAttemptsInsteadOfOfferedDefinitions() = runBlocking {
        val arithmetic = ArithmeticNativeTool()
        val unused = object : NativeTool {
            override val definition = ToolDefinition("selfcheck_read_fixture", "fixture", JSONObject())
            override suspend fun execute(arguments: JSONObject): String = error("not part of the scenario")
        }
        val tools = listOf(arithmetic, unused)
        val fixture = AuditExecutor.fixture(listOf(
            ModelTurn(null, listOf(NativeToolCall("calc", "arithmetic", """{"operation":"multiply","a":17,"b":21}"""))),
            ModelTurn("Finished.")
        ), tools, tools.associate { it.definition.name to ToolPermission.READ_ONLY })
        val evidence = fixture.runFixtureEvidence("Multiply 17 by 21.", null, emptySet(),
            budget = AuditExecutor.ScenarioBudget(1, 1))
        val checks = evidence.checks.associateBy { it.rule.number }
        assertEquals(AuditDecision.Verdict.PASS, checks[12]?.verdict)
        assertEquals(AuditDecision.Verdict.FAIL, checks[13]?.verdict)
        assertEquals(AuditRuleRegistry.Proof.Count(1, 1), checks[12]?.trajectoryCount)
        assertEquals(AuditRuleRegistry.Proof.Count(2, 1), checks[13]?.trajectoryCount)
        assertEquals(1, evidence.answer.toolResults.size)
    }
}
