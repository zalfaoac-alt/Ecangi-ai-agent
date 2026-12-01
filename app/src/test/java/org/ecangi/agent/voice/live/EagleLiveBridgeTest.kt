package org.ecangi.agent.voice.live

import com.google.firebase.ai.type.FunctionCallPart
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
    @Test fun allCommandsUseTheSameCoreAndDuplicateIdCannotReplay() = runTest {
        val requests = mutableListOf<String>()
        val b = EagleLiveBridge({ true }, { true },
            { q -> requests += q; EagleLiveBridge.Result("result", "result") }, { true })
        val phrases = listOf("افتح تطبيق الصور الآن", "كم صورة تظهر؟", "افتح الحاسبة", "احسب 3 زائد 5")
        phrases.forEachIndexed { i, q ->
            val request = call(question = q, id = "turn-$i")
            assertEquals("ANSWER", status(b.handle(request)))
            assertEquals("DUPLICATE_OR_LIMIT", status(b.handle(request)))
        }
        assertEquals(phrases, requests)
    }
    @Test fun unmatchedRequestNeverBypassesConfirmation() = runTest {
        val b = EagleLiveBridge({ true }, { false }, { error("must not execute") }, { true })
        assertEquals("NOT_AUTHORIZED", status(b.handle(call(question = "افتح تطبيق الصور"))))
    }
    @Test fun longSessionDoesNotRejectThe129thFreshRequest() = runTest {
        var executed = 0
        val b = EagleLiveBridge({ true }, { true }, { executed++; EagleLiveBridge.Result("ok","ok") }, { true })
        repeat(150) { assertEquals("ANSWER", status(b.handle(call(id = "id-$it")))) }
        assertEquals(150, executed)
    }
}
