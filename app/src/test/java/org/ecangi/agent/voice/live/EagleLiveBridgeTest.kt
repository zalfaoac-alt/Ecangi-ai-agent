package org.ecangi.agent.voice.live

import com.google.firebase.ai.type.FunctionCallPart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class EagleLiveBridgeTest {
    private fun call(name: String = "ask_eagle", question: String = "ما هو مشروعي؟", id: String = "one") =
        FunctionCallPart(name, mapOf("question" to JsonPrimitive(question)), id)
    private fun status(result: com.google.firebase.ai.type.FunctionResponsePart) =
        (result.response["status"] as JsonPrimitive).content

    @Test fun exactConfirmedQuestionReachesCoreAndAnswerReturnsWithId() = runTest {
        val requested = mutableListOf<String>()
        val executed = mutableListOf<String>()
        val b = EagleLiveBridge({ true }, { requested += it; true },
            { executed += it; EagleLiveBridge.Result("written", "spoken") }, { true })
        val response = b.handle(call())
        assertEquals(listOf("ما هو مشروعي؟"), requested)
        assertEquals(requested, executed)
        assertEquals("ANSWER", status(response))
        assertEquals("one", response.id)
        assertEquals("spoken", (response.response["answer"] as JsonPrimitive).content)
    }
    @Test fun denialNeverRunsCore() = runTest {
        val b = EagleLiveBridge({ true }, { false }, { error("must not run") }, { error("must not share") })
        assertEquals("NOT_AUTHORIZED", status(b.handle(call())))
    }
    @Test fun unavailableOwnerNeverPromptsOrRuns() = runTest {
        val b = EagleLiveBridge({ false }, { error("must not prompt") }, { error("must not run") }, { false })
        assertEquals("OWNER_UNAVAILABLE", status(b.handle(call())))
    }
    @Test fun invalidCallDoesNotPrompt() = runTest {
        val b = EagleLiveBridge({ true }, { error("must not prompt") }, { error("must not run") }, { false })
        assertEquals("INVALID_REQUEST", status(b.handle(call(name = "send_email"))))
        assertEquals("INVALID_REQUEST", status(b.handle(call(question = " "))))
        assertEquals("INVALID_REQUEST", status(b.handle(call(question = "x".repeat(4001)))))
    }
    @Test fun responseIsNotDisclosedWithoutSeparateConsent() = runTest {
        val b = EagleLiveBridge({ true }, { true }, { EagleLiveBridge.Result("private", "secret") }, { false })
        val response = b.handle(call())
        assertEquals("SHARE_NOT_AUTHORIZED", status(response))
        assertEquals("", (response.response["answer"] as JsonPrimitive).content)
    }
    @Test fun duplicateCallCannotExecuteTwice() = runTest {
        var count = 0
        val b = EagleLiveBridge({ true }, { true }, { count++; EagleLiveBridge.Result("ok", "ok") }, { true })
        assertEquals("ANSWER", status(b.handle(call())))
        assertEquals("DUPLICATE_OR_LIMIT", status(b.handle(call())))
        assertEquals(1, count)
    }
    @Test fun stoppedBetweenConsentAndRunFailsClosed() = runTest {
        var available = true
        val b = EagleLiveBridge({ available }, { available = false; true }, { error("must not run") }, { false })
        assertEquals("NOT_AUTHORIZED", status(b.handle(call())))
    }
    @Test fun openAppAndVerificationReturnFixedStatusWithoutSecondApproval() = runTest {
        val records = listOf("screen_read", "open_app", "screen_read").mapIndexed { i, name ->
            org.ecangi.agent.iaaa.ToolExecutionRecord(i.toString(), name, true, """{"ok":true,"private":"DO_NOT_SHARE"}""")
        }
        val b = EagleLiveBridge({ true }, { true },
            { EagleLiveBridge.Result("private", "private", LiveOpenStatus.from(records)) },
            { error("An approved open-app status must not wait for a second confirmation") })
        val response = b.handle(call(question = "افتح الآلة الحاسبة"))
        assertEquals("ANSWER", status(response))
        val answer = (response.response["answer"] as JsonPrimitive).content
        assertFalse(answer.contains("private"))
        assertTrue(answer.contains("متابعة المحادثة"))
    }

    @Test fun secondRequestWhileRunningReportsRunningInsteadOfStacking() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var runs = 0
        var clock = 1_000L
        val b = EagleLiveBridge({ true }, { true }, { runs++; gate.await(); EagleLiveBridge.Result("w", "s") }, { true }, { clock })
        val first = async { b.handle(call(id = "a")) }
        kotlinx.coroutines.yield()
        clock += 7_000
        val second = b.handle(call(question = "ثاني", id = "b"))
        assertEquals("RUNNING", status(second))
        assertTrue((second.response["answer"] as JsonPrimitive).content.contains("ما هو مشروعي؟"))
        val state = b.handle(call(name = "eagle_status", id = "c"))
        assertEquals("RUNNING", status(state))
        assertTrue((state.response["answer"] as JsonPrimitive).content.contains("7s"))
        gate.complete(Unit)
        assertEquals("ANSWER", status(first.await()))
        assertEquals(1, runs)
        val idle = b.handle(call(name = "eagle_status", id = "d"))
        assertEquals("IDLE", status(idle))
        assertTrue((idle.response["answer"] as JsonPrimitive).content.contains("ANSWER"))
    }
    @Test fun toolsDeclareBothFunctions() {
        assertEquals(1, EagleLiveBridge.tools().size)
        assertTrue(EagleLiveBridge.instruction.contains("eagle_status"))
    }
}
