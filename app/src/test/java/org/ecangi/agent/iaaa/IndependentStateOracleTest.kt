package org.ecangi.agent.iaaa

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.ecangi.agent.iaaa.execution.TaskMachine
import org.ecangi.agent.iaaa.spend.SpendInterceptor
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.LocalDate

/** Independent safety invariants, not a copy of the implementation's transition table. */
class IndependentStateOracleTest {
    @get:Rule val tmp = TemporaryFolder()
    private enum class Event { MEASURED_REPLY, HTTP_REFUSAL, LOST_REPLY, BUDGET_REFUSAL }
    private fun <T> permutations(values: List<T>): List<List<T>> =
        if (values.isEmpty()) listOf(emptyList()) else values.flatMap { x ->
            permutations(values - x).map { listOf(x) + it }
        }

    @Test fun allOrderingsOfMeasuredRefusedLostAndBudgetEventsPreserveExactUsageState() {
        val day = LocalDate.now()
        val orders = permutations(Event.values().toList())
        assertEquals(24, orders.size)
        for (order in orders) {
            val ledger = UsageLedger(File(tmp.newFolder(), "usage.json"))
            var measured = 0L
            var uncertain = false
            for (event in order) {
                var wire = 0
                var inFlight: UsageLedger.Measured? = null
                val beforeMeasured = measured
                val spend = SpendInterceptor(
                    { SpendMeter.Status(0, 0, false, if (event == Event.BUDGET_REFUSAL) 0L else 1_000_000L) },
                    { _, _ -> }, { "synthetic budget" })
                val client = OkHttpClient.Builder().addInterceptor(ledger).addInterceptor(spend).addInterceptor {
                    chain ->
                    wire++
                    inFlight = ledger.measuredDay(day)
                    if (event == Event.LOST_REPLY) throw IOException("synthetic accepted request lost")
                    val code = if (event == Event.HTTP_REFUSAL) 401 else 200
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code)
                        .message("synthetic").body("""{"usage":{"prompt_tokens":10,"completion_tokens":2}}""".toResponseBody()).build()
                }.build()
                val result = runCatching { client.newCall(Request.Builder().url("https://example.invalid")
                    .tag(org.ecangi.agent.iaaa.spend.SpendBound::class.java,
                        org.ecangi.agent.iaaa.spend.SpendBound(100)).build()).execute().close() }
                when (event) {
                    Event.MEASURED_REPLY -> { assertTrue(result.isSuccess); measured++ }
                    Event.HTTP_REFUSAL -> assertTrue(result.isSuccess)
                    Event.LOST_REPLY -> { assertTrue(result.isFailure); uncertain = true }
                    Event.BUDGET_REFUSAL -> assertTrue(result.exceptionOrNull() is SpendMeter.BudgetReached)
                }
                assertEquals(if (event == Event.BUDGET_REFUSAL) 0 else 1, wire)
                if (event != Event.BUDGET_REFUSAL) {
                    // Mutation A5-05: observe the actual durable pending marker at the wire boundary, before
                    // settlement.
                    assertEquals("in-flight pending order=$order event=$event",
                        UsageLedger.Day(beforeMeasured, beforeMeasured*10, 0, beforeMeasured*2, partial = true),
                        inFlight?.day)
                    assertEquals("in-flight may not be presented complete", false, inFlight?.complete)
                } else assertNull("a prewire budget refusal does not enter the wire", inFlight)
                val actual = ledger.measuredDay(day)
                val expected = if (measured == 0L && !uncertain) null
                    else UsageLedger.Day(measured, measured*10, 0, measured*2, partial = uncertain)
                assertEquals("order=$order event=$event", expected, actual.day)
                assertEquals("completeness order=$order event=$event", !uncertain, actual.complete)
            }
        }
    }

    @Test fun everyTaskStateAndEventRespectsTerminalApprovalAndUncertainEffectInvariants() {
        val s = TaskMachine.State.values()
        val events = TaskMachine.Event.values()
        for (state in s) for (event in events) {
            val actual = TaskMachine.next(state, event)
            val label = "$state/$event"
            if (state.terminal) assertNull("terminal cannot reopen: $label", actual)
            if (event == TaskMachine.Event.START && state != TaskMachine.State.QUEUED)
                assertNull("no unauthorized start: $label", actual)
            if (state == TaskMachine.State.WAITING_FOR_APPROVAL) {
                val expected = when (event) {
                    TaskMachine.Event.APPROVED -> TaskMachine.State.QUEUED
                    TaskMachine.Event.DENIED, TaskMachine.Event.CANCEL -> TaskMachine.State.CANCELLED
                    else -> null
                }
                assertEquals("approval barrier: $label", expected, actual)
            }
            if (state == TaskMachine.State.OUTCOME_UNKNOWN) {
                val expected = when (event) {
                    TaskMachine.Event.OWNER_CONFIRMED_DONE, TaskMachine.Event.OWNER_RETRY -> TaskMachine.State.QUEUED
                    TaskMachine.Event.UNCERTAIN, TaskMachine.Event.CANCEL -> TaskMachine.State.OUTCOME_UNKNOWN
                    else -> null
                }
                assertEquals("possible effect cannot be replayed or erased: $label", expected, actual)
            }
            if (event == TaskMachine.Event.VERIFIED && state != TaskMachine.State.VERIFYING)
                assertNull("no verified completion before check: $label", actual)
        }
    }
}
