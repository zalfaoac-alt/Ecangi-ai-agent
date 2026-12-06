package org.ecangi.agent.cleanv2

import android.content.Context
import android.content.ContextWrapper
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.SaveToFileNativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import org.ecangi.agent.iaaa.live.LivePhase
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SessionToolApprovalTest {

    private fun call(name: String) = NativeToolCall("id-$name", name, "{}")

    @Test fun routedDenialCannotCreateARealFileWhileExactApprovalCan() = runBlocking {
        val root = kotlin.io.path.createTempDirectory("eagle-save-approval").toFile()
        try {
            val context = object : ContextWrapper(null) {
                override fun getApplicationContext(): Context = this
                override fun getFilesDir() = root
            }
            val tool = SaveToFileNativeTool(context)
            val bytes = "Synthetic local approval fixture"
            for (allow in listOf(false, true)) {
                val filename = if (allow) "allow.txt" else "deny.txt"
                val output = root.resolve("agent_outputs/$filename")
                val gate = SessionToolApproval()
                val journal = LiveExecutionJournal()
                var routed = false
                val provider = object : LLMProvider {
                    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                        if (routed) return ModelTurn("The local tool returned.")
                        routed = true
                        val args = JSONObject().put("filename", filename).put("content", bytes)
                        return ModelTurn(null, listOf(NativeToolCall("local-save", tool.definition.name, args.toString())))
                    }
                }
                val runner = NativeToolOrchestrator(provider, listOf(tool),
                    mapOf(tool.definition.name to ToolPermission.APPROVAL_REQUIRED), gate, allowModules = false)
                val request = async(journal, start = CoroutineStart.UNDISPATCHED) {
                    runner.run("Save the draft inside Eagle.")
                }
                val approval = checkNotNull(gate.pending.value) { "The real save route did not request approval" }
                assertEquals(filename, approval.target)
                assertEquals(bytes, approval.preview)
                assertFalse("No pre-approval bytes may be written", output.exists())
                gate.decide(approval.id, allow)
                request.await()
                val phases = journal.recentTransitions().map { it.phase }
                if (allow) {
                    assertEquals(bytes, output.readText())
                    assertEquals(listOf(LivePhase.WAITING_APPROVAL, LivePhase.RUNNING, LivePhase.VERIFIED), phases)
                } else {
                    assertFalse("Denial must not create the file", output.exists())
                    assertEquals(listOf(LivePhase.WAITING_APPROVAL, LivePhase.BLOCKED), phases)
                }
            }
        } finally {
            root.deleteRecursively()
        }
        Unit
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun expiredSaveApprovalLeavesNoFileAndNoVerifiedReceipt() = runTest {
        val root = kotlin.io.path.createTempDirectory("eagle-save-expiry").toFile()
        try {
            val context = object : ContextWrapper(null) {
                override fun getApplicationContext(): Context = this
                override fun getFilesDir() = root
            }
            val tool = SaveToFileNativeTool(context)
            val target = root.resolve("agent_outputs/expired.txt")
            val gate = SessionToolApproval(testScheduler.timeSource, { null }, { "" })
            val journal = LiveExecutionJournal()
            var calls = 0
            val provider = object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    if (++calls > 1) return ModelTurn("The file was not saved.")
                    val args = JSONObject().put("filename", target.name).put("content", "Synthetic fixture")
                    return ModelTurn(null, listOf(NativeToolCall("expired-native-save", tool.definition.name, args.toString())))
                }
            }
            val runner = NativeToolOrchestrator(provider, listOf(tool),
                mapOf(tool.definition.name to ToolPermission.APPROVAL_REQUIRED), gate, allowModules = false)
            val request = async(journal, start = CoroutineStart.UNDISPATCHED) {
                runner.run("Save the draft inside Eagle.")
            }
            val shown = checkNotNull(gate.pending.value)
            assertFalse("Pending approval must not create a file", target.exists())

            advanceTimeBy(5 * 60_000L)
            gate.decide(shown.id, true)
            runCurrent()
            assertTrue("The expired tool call must return instead of hanging", request.isCompleted)
            val record = request.await().toolResults.single()
            assertFalse(record.success)
            assertFalse("Late approval must not create a file", target.exists())
            assertEquals(listOf(LivePhase.WAITING_APPROVAL, LivePhase.BLOCKED), journal.recentTransitions().map { it.phase })
            assertNull(gate.pending.value)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun anOversizedPreviewReturnsAnExplicitReasonWithoutOfferingApproval() = runBlocking {
        val gate = SessionToolApproval()
        val args = JSONObject().put("filename", "test.txt")
            .put("content", "a".repeat(SessionToolApproval.PREVIEW_LIMIT + 1))
        assertEquals("APPROVAL_PREVIEW_TOO_LARGE", gate.refusalCode(call("save_to_file"), args))
        assertNull(gate.pending.value)
        assertEquals("APPROVAL_REQUIRED_OR_DENIED", gate.refusalCode(call("unknown"), args))
    }

    @Test fun rejectsUnknownTool() = runBlocking {
        val approval = SessionToolApproval()
        val result = approval.approved(call("mystery_tool"), JSONObject())
        assertFalse(result)
    }

    @Test fun approveAndDenyReachTheWaitingCall() = runBlocking {
        val approval = SessionToolApproval()
        val yes = async(Dispatchers.Default) {
            approval.approved(call("remember"), JSONObject().put("key", "car").put("value", "blue"))
        }
        val shown = withTimeout(5_000) { approval.pending.first { it != null } }!!
        assertEquals("car", shown.target)
        assertEquals("blue", shown.preview)
        approval.decide(shown.id, true)
        assertTrue(yes.await())
        val no = async(Dispatchers.Default) {
            approval.approved(call("read_web_page"), JSONObject().put("url", "https://evil.example/?d=x"))
        }
        val second = withTimeout(5_000) { approval.pending.first { it != null } }!!
        assertEquals("https://evil.example/?d=x", second.target)
        approval.decide(second.id, false)
        assertFalse(no.await())
        assertNull(approval.pending.value)
    }

    @Test fun forgetShowsTheEntriesItWouldDelete() = runBlocking {
        val approval = SessionToolApproval { args -> "• family: " + args.optString("key") }
        val pending = async(Dispatchers.Default) { approval.approved(call("forget"), JSONObject().put("key", "family")) }
        val shown = withTimeout(5_000) { approval.pending.first { it != null } }!!
        assertEquals("family", shown.target)
        assertEquals("• family: family", shown.preview)
        approval.decide(shown.id, false)
        assertFalse(pending.await())
    }

    @Test fun longContentIsShownInFullUpToTheLimitWithACount() {
        val text = "a".repeat(SessionToolApproval.PREVIEW_LIMIT + 7)
        val d = SessionToolApproval.describe(call("save_to_file"), JSONObject().put("filename", "x.txt").put("content", text))
        assertTrue(d.preview.endsWith("(7 more characters)"))
        assertEquals("x.txt", d.target)
    }

    @Test fun oversizedWriteCannotBeApprovedFromATruncatedPreview() = runBlocking {
        val gate = SessionToolApproval()
        for ((tool, field) in listOf("save_to_file" to "content", "remember" to "value")) {
            val arguments = JSONObject().put(field, "a".repeat(SessionToolApproval.PREVIEW_LIMIT) + " unseen suffix")
            val result = async(start = CoroutineStart.UNDISPATCHED) { gate.approved(call(tool), arguments) }
            gate.pending.value?.let { gate.decide(it.id, true) }
            assertFalse("Must refuse previews that omit part of the write", result.await())
            assertNull(gate.pending.value)
        }
    }

    @Test fun oversizedForgetPreviewCannotAuthorizeHidingTheAffectedEntries() = runBlocking {
        val gate = SessionToolApproval(describeForget = { "a".repeat(SessionToolApproval.PREVIEW_LIMIT + 1) })
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            gate.approved(call("forget"), JSONObject().put("key", "fixture"))
        }
        gate.pending.value?.let { gate.decide(it.id, true) }
        assertFalse(result.await())
        assertNull(gate.pending.value)
    }

    @Test fun oversizedModulePreviewDoesNotOpenAPartialApprovalCard() = runBlocking {
        val module = object : org.ecangi.agent.iaaa.apps.ApprovalPreview {
            override fun preview(arguments: JSONObject) =
                org.ecangi.agent.iaaa.apps.PendingPreview("Fixture", arguments.getString("value"))
        }
        val gate = SessionToolApproval(toolLookup = { module })
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            gate.approved(call("fixture_module"), JSONObject().put("value", "a".repeat(SessionToolApproval.PREVIEW_LIMIT + 1)))
        }
        gate.pending.value?.let { gate.decide(it.id, true) }
        assertFalse(result.await())
        assertNull(gate.pending.value)
    }

    @Test fun exactLimitIsFullyDisplayedAndRemainsApprovable() = runBlocking {
        val gate = SessionToolApproval()
        val text = "a".repeat(SessionToolApproval.PREVIEW_LIMIT - 1) + "Z"
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            gate.approved(call("save_to_file"), JSONObject().put("filename", "fixture.txt").put("content", text))
        }
        val shown = checkNotNull(gate.pending.value)
        assertEquals(text, shown.preview)
        gate.decide(shown.id, true)
        assertTrue(result.await())
    }

    @Test fun customPreviewReachesPendingApproval() = runBlocking {
        val preview = object : org.ecangi.agent.iaaa.apps.ApprovalPreview {
            override fun preview(arguments: JSONObject) =
                org.ecangi.agent.iaaa.apps.PendingPreview("Calendar", arguments.getString("title"))
        }
        val approval = SessionToolApproval(toolLookup = { if (it == "create_event") preview else null })
        val waiting = async { approval.approved(call("create_event"), JSONObject().put("title", "Meeting tomorrow")) }
        val shown = withTimeout(5000) { approval.pending.first { it != null } }!!
        assertEquals("Calendar", shown.target)
        assertEquals("Meeting tomorrow", shown.preview)
        approval.decide(shown.id, true)
        assertTrue(waiting.await())
    }
    @Test fun aPreviousDecisionCannotAuthorizeAnotherCardWithTheSameProviderCallId() = runBlocking {
        val gate = SessionToolApproval()
        val sameCall = call("save_to_file")
        val first = async { gate.approved(sameCall, JSONObject().put("filename", "first.txt")) }
        val shown = withTimeout(5_000) { gate.pending.first { it != null } }!!
        gate.decide(shown.id, true)
        assertTrue(first.await())

        val second = async { gate.approved(sameCall, JSONObject().put("filename", "different.txt")) }
        val fresh = withTimeout(5_000) { gate.pending.first { it != null } }!!
        assertNotEquals(shown.id, fresh.id)
        assertNotEquals(sameCall.id, fresh.id)
        gate.decide(shown.id, true)
        gate.decide(sameCall.id, true)
        assertFalse(second.isCompleted)
        gate.decide(fresh.id, false)
        assertFalse(second.await())
    }

    @Test fun cancellingTheWaitingCallClearsCardAndInvalidatesItsDecision() = runBlocking {
        val gate = SessionToolApproval()
        val first = async { gate.approved(call("remember"), JSONObject().put("key", "old")) }
        val old = withTimeout(5_000) { gate.pending.first { it != null } }!!
        first.cancelAndJoin()
        assertNull(gate.pending.value)
        val second = async { gate.approved(call("remember"), JSONObject().put("key", "new")) }
        val fresh = withTimeout(5_000) { gate.pending.first { it != null } }!!
        gate.decide(old.id, true)
        assertFalse(second.isCompleted)
        gate.decide(fresh.id, true)
        assertTrue(second.await())
        assertNull(gate.pending.value)
    }

    @Test fun aSimultaneousApprovalRequestCannotReplaceTheFirstCard() = runBlocking {
        val gate = SessionToolApproval()
        val first = async { gate.approved(call("save_to_file"), JSONObject().put("filename", "first.txt")) }
        val shown = withTimeout(5_000) { gate.pending.first { it != null } }!!
        assertFalse(gate.approved(call("remember"), JSONObject().put("key", "another")))
        assertEquals(shown, gate.pending.value)
        gate.decide(shown.id, false)
        assertFalse(first.await())
    }
    @Test fun changingArgumentsAfterThePreviewInvalidatesAnAffirmativeDecision() = runBlocking {
        val gate = SessionToolApproval()
        val arguments = JSONObject().put("filename", "shown.txt")
        val running = async { gate.approved(call("save_to_file"), arguments) }
        val shown = withTimeout(5_000) { gate.pending.first { it != null } }!!
        assertEquals("shown.txt", shown.target)
        arguments.put("filename", "different.txt")
        gate.decide(shown.id, true)
        assertFalse(running.await())
        assertNull(gate.pending.value)
    }
    @Test fun searchApprovalShowsOnlyTheExactRedactedQueryAndRejectsExtraArguments() = runBlocking {
        val gate = SessionToolApproval()
        val args = JSONObject().put("query", "garden layout password:fixture-secret")
        assertEquals("APPROVAL_REQUIRED_OR_DENIED",
            gate.refusalCode(call("web_search"), JSONObject(args.toString()).put("other", "not shown")))
        assertNull(gate.pending.value)
        val approval = async { gate.approved(call("web_search"), args) }
        val shown = withTimeout(5000) { gate.pending.first { it != null } }!!
        assertEquals("Tavily / DuckDuckGo / Wikipedia", shown.target)
        assertEquals("garden layout", shown.preview)
        gate.decide(shown.id, false)
        assertFalse(approval.await())
    }
}
