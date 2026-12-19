package org.ecangi.agent.voice.live

import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionResponsePart
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveToolPumpTest {
    private fun call(id: String) = FunctionCallPart("ask_eagle", mapOf("question" to JsonPrimitive(id)), id)
    private fun response(c: FunctionCallPart) = FunctionResponsePart(c.name, JsonObject(mapOf("status" to JsonPrimitive("ANSWER"))), c.id)

    @Test fun receiverCanContinueWhileToolIsWaitingAndSecondTurnReturns() = runTest {
        val permit = CompletableDeferred<Unit>()
        val sent = mutableListOf<String?>()
        val pump = LiveToolPump({ c -> if (c.id == "open") permit.await(); response(c) }, { sent += it.map { r -> r.id } })
        val job = launch { pump.run() }
        pump.submit(listOf(call("open"))); runCurrent()
        assertTrue(pump.busy)
        pump.submit(listOf(call("count"))); runCurrent()
        assertTrue(sent.isEmpty())
        permit.complete(Unit); runCurrent()
        assertEquals(listOf("open", "count"), sent)
        assertFalse(pump.busy)
        pump.close(); job.cancelAndJoin()
    }
    @Test fun cancellationStopsOnlyMatchingToolAndNextCommandCompletes() = runTest {
        val sent = mutableListOf<String?>()
        val pump = LiveToolPump({ c -> if (c.id == "cancel") awaitCancellation() else response(c) },
            { sent += it.map { r -> r.id } })
        val job = launch { pump.run() }
        pump.submit(listOf(call("cancel"), call("next"))); runCurrent()
        pump.cancel(listOf("cancel")); runCurrent()
        assertEquals(listOf("next"), sent)
        pump.submit(listOf(call("third"))); runCurrent()
        assertEquals(listOf("next", "third"), sent)
        pump.close(); job.cancelAndJoin()
    }
    @Test fun exceptionAndMismatchedResponseIdAreContained() = runTest {
        val sent = mutableListOf<FunctionResponsePart>()
        val pump = LiveToolPump({ c -> when(c.id) {
            "error" -> error("fixture")
            "wrong" -> response(call("different"))
            else -> response(c)
        } }, { sent += it })
        val job = launch { pump.run() }
        pump.submit(listOf(call("error"), call("wrong"), call("ok"))); runCurrent()
        assertEquals(listOf("error","wrong","ok"), sent.map { it.id })
        assertEquals(listOf("CORE_UNAVAILABLE","INVALID_CORE_RESPONSE","ANSWER"), sent.map { (it.response["status"] as JsonPrimitive).content })
        pump.close(); job.cancelAndJoin()
    }
    @Test fun localCancellationReturnsOneCorrelatedResultAndNextCallCompletes() = runTest {
        val sent = mutableListOf<FunctionResponsePart>()
        val pump = LiveToolPump({ c ->
            if (c.id == "local") throw CancellationException("fixture")
            response(c)
        }, { sent += it })
        val worker = launch { pump.run() }
        try {
            pump.submit(listOf(call("local"), call("next"))); runCurrent()
            assertEquals(listOf("local", "next"), sent.map { it.id })
            assertEquals("CORE_CANCELLED", (sent.first().response["status"] as JsonPrimitive).content)
            assertTrue((sent.first().response["answer"] as JsonPrimitive).content.isNotBlank())
        } finally { pump.close(); worker.cancelAndJoin() }
    }
}
