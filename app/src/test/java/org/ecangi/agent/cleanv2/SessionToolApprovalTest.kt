package org.ecangi.agent.cleanv2

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionToolApprovalTest {

    private fun call(name: String) = NativeToolCall("id-$name", name, "{}")

    @Test fun anOversizedPreviewReturnsAnExplicitReasonWithoutOfferingApproval() = runBlocking {
        val gate = SessionToolApproval()
        val args = JSONObject().put("filename", "test.txt")
            .put("content", "a".repeat(SessionToolApproval.PREVIEW_LIMIT + 1))
        assertEquals("APPROVAL_PREVIEW_TOO_LARGE", gate.refusalCode(call("save_to_file"), args))
        assertNull(gate.pending.value)
        assertEquals("APPROVAL_REQUIRED_OR_DENIED", gate.refusalCode(call("factory_reset"), args))
    }

    @Test fun aToolNobodyClassifiedIsShownWholeAndRunsOnlyAfterHisYes() = runBlocking {
        val approval = SessionToolApproval()
        val asked = async(Dispatchers.Default) { approval.approved(call("mystery_tool"), JSONObject()
            .put("target", "garden lamp")) }
        val shown = withTimeout(5_000) { approval.pending.first { it != null } }!!
        assertTrue(shown.preview, "garden lamp" in shown.preview)
        approval.decide(shown.id, false)
        assertFalse(asked.await())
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
        val pending = async(Dispatchers.Default) { approval.approved(call("forget"),
            JSONObject().put("key", "family")) }
        val shown = withTimeout(5_000) { approval.pending.first { it != null } }!!
        assertEquals("family", shown.target)
        assertEquals("• family: family", shown.preview)
        approval.decide(shown.id, false)
        assertFalse(pending.await())
    }

    @Test fun anEntryAddedWhileHeReadsTheListIsNotDeletedByHisYes() = runBlocking {
        var entries = "• family: one"
        val approval = SessionToolApproval { entries }
        for (added in listOf(true, false)) {
            val pending = async(Dispatchers.Default) { approval.approved(call("forget"), JSONObject().put("key",
                "family")) }
            val shown = withTimeout(5_000) { approval.pending.first { it != null } }!!
            if (added) entries += "\n• family: two"
            approval.decide(shown.id, true)
            assertEquals(!added, pending.await())
        }
    }

    @Test fun longContentIsShownInFullUpToTheLimitWithACount() {
        val text = "a".repeat(SessionToolApproval.PREVIEW_LIMIT + 7)
        val d = speaking("en") { SessionToolApproval.describe(call("save_to_file"),
            JSONObject().put("filename", "x.txt").put("content", text)) }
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
            gate.approved(call("fixture_module"), JSONObject().put("value",
                "a".repeat(SessionToolApproval.PREVIEW_LIMIT + 1)))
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
        val nonReplayed = !second.isCompleted
        assertFalse(second.isCompleted)
        gate.decide(fresh.id, false)
        assertFalse(second.await())
        val rule = org.ecangi.agent.iaaa.selfcheck.AuditRuleRegistry
        val proof = org.ecangi.agent.iaaa.selfcheck.AuditRuleRegistry.Proof.ApprovalContinuity(
            true, fresh.target == "different.txt", nonReplayed, rendered = null)
        assertEquals(org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict.INSUFFICIENT_EVIDENCE,
            rule.evaluate(28, org.ecangi.agent.iaaa.selfcheck.AuditRuleRegistry.Case(
                setOf(org.ecangi.agent.iaaa.selfcheck.AuditRuleRegistry.When.MULTIPLE_APPROVALS), true, proof)).verdict)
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
        assertEquals("Tavily / Exa / DuckDuckGo / Wikipedia", shown.target)
        assertEquals("garden layout", shown.preview)
        gate.decide(shown.id, false)
        assertFalse(approval.await())
    }

    @Test fun cognitionApprovalShowsOnlyTheOwnersActualQuestionAndLabCanBeDenied() = runBlocking {
        val gate = SessionToolApproval()
        val question = "Compare these synthetic plans"
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            kotlinx.coroutines.withContext(org.ecangi.agent.iaaa.phone.PhoneIntents.Owner(question)) {
                gate.approved(call("advanced_reason"), JSONObject().put("kind", "LOGIC").put("stakes", "LOW"))
            }
        }
        val first = withTimeout(5_000) { gate.pending.first { it != null } }!!
        assertEquals(question, first.preview)
        gate.decide(first.id, false)
        assertFalse(pending.await())
        val lab = async(start = CoroutineStart.UNDISPATCHED) {
            gate.approved(call("controlled_improvement"), JSONObject()) }
        val second = withTimeout(5_000) { gate.pending.first { it != null } }!!
        assertEquals("controlled_improvement", second.tool)
        gate.decide(second.id, false)
        assertFalse(lab.await())
    }
}
