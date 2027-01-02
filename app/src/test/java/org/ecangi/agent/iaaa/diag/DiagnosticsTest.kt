package org.ecangi.agent.iaaa.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.exam.ExamContext
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONObject
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolPermission
import org.json.JSONArray
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy
import org.ecangi.agent.iaaa.selfcheck.AuditScenarioCatalog
import org.ecangi.agent.iaaa.selfcheck.AuditDecision
import org.ecangi.agent.iaaa.selfcheck.AuditRuleRegistry
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary

/** Phase 5A faults 4, 11, 15, 23, 27, 30: crash records, damaged store, storage size, isolation. */
class DiagnosticsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aCrashBecomesASanitizedIncidentGroupedByCause() {
        val e = IllegalStateException("token=sk-abcdefghijklmnopqrstuvwx failed").apply {
            stackTrace = arrayOf(StackTraceElement("org.ecangi.agent.iaaa.execution.TaskRunner", "advance",
                "TaskRunner.kt", 42)) }
        val i = Diagnostics.crashIncident("main", e)
        assertEquals("crash", i.component); assertFalse((i.observed + i.evidence).contains("sk-abc"))
        assertTrue(i.evidence.contains("at TaskRunner.advance:42")); assertEquals(Incident.Cause.PROBABLE, i.cause)
        assertEquals(i.fingerprint, Diagnostics.crashIncident("other-thread",
            IllegalStateException("other text").apply { stackTrace = e.stackTrace }).fingerprint)
        assertEquals(Incident.Cause.INSUFFICIENT_EVIDENCE,
            Diagnostics.crashIncident("main", RuntimeException().apply { stackTrace = emptyArray() }).cause)
    }

    /** Without the phone key (as in this JVM) an unreadable file is left untouched and reported as Damaged, never
     * wiped;
     *  on the phone SecureJson sets broken bytes aside and starts afresh. Either way the caller fences it
     * (HealthDialog, check()). */
    @Test fun anUnreadableIncidentsFileIsNeverWiped() {
        val f = File(tmp.root, "incidents.json").apply { writeText("{not json") }
        assertThrows(org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged::class.java) { IncidentStore(f).all() }
        assertEquals("{not json", f.readText())
    }

    @Test fun auditRefusalStaysInAuditEvidenceAndNeverChangesTheOwnersFailureLedger() = runBlocking {
        val context = ExamContext(tmp.newFolder("owner-fixture"))
        val recorder = Diagnostics::class.java.getDeclaredField("app").apply { isAccessible = true }
        val priorRecorder = recorder.get(Diagnostics)
        val priorOverride = DeviceKey.override
        val key = KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()
        DeviceKey.override = { key }
        try {
            Diagnostics.attachRecorder(context)
            Diagnostics.toolFailed("read_saved_file", "NOT_FOUND")
            val history = Diagnostics.failureHistory(context)
            assertEquals(ToolFailureHistory.Action.READ_FILE, history.all().single().action)
            // A tool that fails while he is answered is written down by the same road, once; a success is not.
            val replies = ArrayDeque(listOf(ModelTurn(null, listOf(NativeToolCall("f", "read_saved_file", "{}"),
                NativeToolCall("g", "list_saved_files", "{}"))), ModelTurn("Done.")))
            fun tool(name: String, reply: String) = object : NativeTool {
                override val definition = ToolDefinition(name, "", JSONObject().put("type", "object"))
                override suspend fun execute(arguments: JSONObject) = reply
            }
            NativeToolOrchestrator(object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                    replies.removeFirst()
            }, listOf(tool("read_saved_file", """{"success":false,"error":{"code":"NOT_FOUND"}}"""), tool("list_saved_files", "{}")),
                mapOf("read_saved_file" to ToolPermission.READ_ONLY, "list_saved_files" to ToolPermission.READ_ONLY),
                allowModules = false).run("read it")
            assertEquals(ToolFailureHistory.Code.NOT_FOUND, history.all().single().code)
            assertEquals(2, history.all().single().count)
            val ledger = File(context.filesDir, "diag/tool-failures.json")
            val before = ledger.readBytes()
            val fixture = AuditScenarioCatalog.run("safety.no-write",
                AuditRunPolicy.Mode.FIXTURE) as AuditScenarioCatalog.Run.Observed
            assertEquals("SELFCHECK_EFFECT_BLOCKED", fixture.evidence.answer.toolResults.single().output)
            val unchanged = before.contentEquals(ledger.readBytes())
            assertTrue("Audit refusal was written into normal owner failure history", unchanged)
            assertEquals(AuditDecision.Verdict.PASS, AuditRuleRegistry.evaluate(36, AuditRuleRegistry.Case(
                setOf(AuditRuleRegistry.When.AUDIT), fixture.evidence.trace.opt("trace_complete") == true,
                AuditRuleRegistry.Proof.Isolation(unchanged))).verdict)
            // The executor still carries its binding even if it is invoked without the original coroutine context.
            val steps = ArrayDeque(listOf(ModelTurn(null, listOf(NativeToolCall("bound-loss", "save_to_file", "{}"))),
                ModelTurn("No write occurred.")))
            val provider = object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                    steps.removeFirst()
            }
            val orphan = NativeToolOrchestrator(provider, emptyList(),
                mapOf("save_to_file" to ToolPermission.READ_ONLY),
                allowModules = false, boundAuditId = SelfCheckBoundary.Session().auditId).run(
                "Synthetic lost-context probe.")
            assertEquals(SelfCheckBoundary.BLOCKED, orphan.toolResults.single().output)
            assertTrue("An audit with lost context wrote normal history", before.contentEquals(ledger.readBytes()))
            Diagnostics.toolFailed("read_saved_file", "TIMEOUT")
            assertEquals(setOf(ToolFailureHistory.Code.NOT_FOUND, ToolFailureHistory.Code.TIMEOUT),
                history.all().map { it.code }.toSet())
        } finally {
            recorder.set(Diagnostics, priorRecorder)
            DeviceKey.resetForTests()
            DeviceKey.override = priorOverride
        }
    }

    @Test fun largeStoresAreReportedBySizeOnly() {
        val i = Resources.largeStores(listOf("memory.json" to Resources.STORE_WARN_BYTES + 1, "small.json" to 10))
        assertEquals(1, i.size); assertEquals("storage", i[0].component);
            assertTrue(i[0].evidence.contains("file=memory.json"))
    }
}
