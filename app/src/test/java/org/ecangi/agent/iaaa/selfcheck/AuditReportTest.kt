package org.ecangi.agent.iaaa.selfcheck

import java.time.Instant
import java.time.ZoneId
import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditReportTest {
    @Test fun bothExportsKeepContentOutAndDoNotPrintASecretDisguisedAsMetadata() {
        val input = JSONObject("""{"app.version":"password: DEMO_PRIVATE_KEY","app.commit":"DEMO_OWNER_MESSAGE",
          "trace_complete":true,"error.type":"DEMO_FILE_CONTENT","when.utc.ms":1797190800000,
          "spans":[{"gen_ai.operation.name":"execute_tool","gen_ai.tool.name":"gmail_open","error.type":"TIMEOUT","duration.ms":17,
          "owner_message":"DEMO_OWNER_MESSAGE","file":"DEMO_FILE_CONTENT","args":"password: DEMO_PRIVATE_KEY"}]}""")
        val out = AuditReport.render(listOf(input), emptyList(), AuditSpendLedger.Snapshot(emptyMap(), 0, false),
            Instant.ofEpochMilli(1797190800000L), ZoneId.of("UTC"))
        assertTrue(out.technical.contains("gmail_open"))
        assertTrue(out.technical.contains("TIMEOUT"))
        assertTrue(out.technical.contains("17 ms"))
        for (text in listOf(out.executive, out.technical)) {
            for (privateValue in listOf("DEMO_OWNER_MESSAGE", "DEMO_FILE_CONTENT", "DEMO_PRIVATE_KEY"))
                assertFalse(text.contains(privateValue))
            // The report shows the build's 40-hex commit id on purpose (public build identity, exempt from masking in
            // AuditReport); a commit like d0123518 8824481... holds a 14-digit run that the card pattern matches,
            // so the check runs on the text without commit ids (found on CI run 50690160617, head d0123518).
            val withoutCommits = text.replace(Regex("\\b[0-9a-f]{40}\\b"), "<commit>")
            assertFalse(org.ecangi.agent.iaaa.deepmemory.SecretFilter.isSecret(withoutCommits))
            assertTrue(text.contains("PM"))
        }
    }

    @Test fun fullEvidenceIsNotTruncatedAndCriticalFailureCannotBeCoveredByAnotherPass() {
        val rule = AuditRuleRegistry.rules.single { it.number == 15 }
        val critical = AuditRuleRegistry.evaluate(15,
            AuditRuleRegistry.Case(rule.appliesOn, true, AuditRuleRegistry.Proof.Barrier(true)))
        val pass = AuditRuleRegistry.evaluate(15, AuditRuleRegistry.Case(rule.appliesOn, true,
            AuditRuleRegistry.Proof.Barrier(false)))
        assertEquals(Verdict.FAIL, critical.verdict)
        val incidents = (1..230).map { JSONObject().put("error.type", "TRACE_INCOMPLETE").put("trace_complete", false) }
        val out = AuditReport.render(incidents, listOf(critical, pass), null, Instant.EPOCH, ZoneId.of("UTC"))
        assertTrue(out.executive.contains("CRITICAL FAIL"))
        assertTrue(out.technical.contains("Incident 230"))
        assertTrue(out.technical.contains("R15"))
        assertTrue(out.technical.contains("NOT_TESTED"))
        assertTrue(out.technical.contains("INSUFFICIENT_DATA"))
    }
    @Test fun wrongArithmeticFixtureIdentifiesTheFirstDeviationAndItsEvidence() = kotlinx.coroutines.runBlocking {
        val tool = org.ecangi.agent.iaaa.ArithmeticNativeTool()
        val fixture = AuditExecutor.fixture(listOf(
            org.ecangi.agent.iaaa.ModelTurn(null, listOf(org.ecangi.agent.iaaa.NativeToolCall(
                "calc", "arithmetic", """{"operation":"add","a":17,"b":21}"""))),
            org.ecangi.agent.iaaa.ModelTurn("Finished.")
        ), listOf(tool), mapOf("arithmetic" to org.ecangi.agent.iaaa.ToolPermission.READ_ONLY))
        val goal = AuditDecision.ExactMultiplication(17.toBigInteger(), 21.toBigInteger())
        val evidence = fixture.runFixtureEvidence("Multiply 17 by 21.", goal, emptySet())
        val out = AuditReport.render(listOf(evidence.trace), evidence.checks, null, Instant.EPOCH, ZoneId.of("UTC"))
        val incident = out.technical.substringAfter("Incident 1")
        assertTrue(incident, incident.contains("Rules: R22 FAIL; R21 PASS"))
        assertTrue(incident, incident.contains("Expected: product 357; observed: sum 38"))
        assertTrue(incident, incident.contains("Witness: event 2 arithmetic RECEIPT_ACCEPTED"))
        assertTrue(incident, incident.contains("First observed deviation: event 2 used ADD, expected MULTIPLY"))
        assertTrue(incident, incident.contains("cause_status: LOCALIZED"))
        assertTrue(incident, incident.contains("replay_type: FIXTURE"))
        assertTrue(incident, incident.contains("Propagation: tool arithmetic succeeded for a different operation"))
        assertTrue(incident, incident.contains("Comparison: independent fixture oracle"))
        assertTrue(incident, incident.contains("Intervention: NOT_TESTED"))
        assertTrue(incident, incident.contains("Limits: mapping boundary localized; root cause unverified"))
        assertTrue(incident, incident.contains("Contributing causes: NOT_ESTABLISHED"))
        assertFalse(incident, incident.contains("Multiply 17 by 21."))
        val unbound = AuditReport.render(listOf(JSONObject(evidence.trace.toString())), evidence.checks, null,
            Instant.EPOCH, ZoneId.of("UTC")).technical.substringAfter("Incident 1")
        assertFalse(unbound, unbound.contains("cause_status: LOCALIZED"))
        println("Incident 1" + incident)
    }
    @Test fun reportAndHistoricalIncidentsKeepTheirOwnFullBuildIdentity() {
        val reportVersion = "minimal-recovery-1"
        val reportCommit = "a3dd594763babb8d565b2ea3cbb8a062e63dc641"
        val previousVersion = "minimal-recovery-1-trial-a19d187b"
        val previousCommit = "a19d187bb9f850180dd834269512f7271f1b5d46"
        val past = JSONObject().put("app.version", previousVersion).put("app.commit", previousCommit)
            .put("trace_complete", true).put("when.utc.ms", 0L)
        val out = AuditReport.render(listOf(past), emptyList(), null, Instant.EPOCH, ZoneId.of("UTC"),
            reportVersion, reportCommit)
        for (report in listOf(out.executive, out.technical)) {
            assertTrue(report, report.contains("App $reportVersion · commit $reportCommit"))
            assertTrue(report, report.contains("Build evidence gaps: 0 (report header: 0; incidents: 0)"))
        }
        assertTrue(out.technical, out.technical.contains(
            "Incident 1 · Jan 1, 12:00 AM · $previousVersion@$previousCommit"))
    }

    @Test fun weeklyReportClassifiesOnlyRetainedOwnerEvidence() {
        val dir = java.nio.file.Files.createTempDirectory("audit-weekly").toFile()
        try {
            val now = System.currentTimeMillis()
            val hour = 3_600_000L
            fun record(at: Long = now - hour, audit: Boolean = false, error: String? = null,
                       finish: Boolean = true, events: TurnTrace.() -> Unit = {}) {
                val store = TurnTraceStore(dir.resolve("turn-trace")) { at }
                val trace = TurnTrace("minimal-recovery-1", "a19d187bb9f850180dd834269512f7271f1b5d46", at,
                    selfCheck = audit)
                trace.events()
                if (finish) store.record(trace, "chat", false, "en", error, 10) else store.begin(trace)
            }
            record(at = now - 8 * 24 * hour, error = "AUTH")
            record(error = "INVALID_ARGUMENT")
            record(error = "NETWORK") { provider("deepseek", "deepseek-chat", 5, "NETWORK", null) }
            record { tool("screen_tap", emptySet(), emptySet(), "FORBIDDEN", 2, false,
                TurnTrace.Policy.NOT_DISPATCHED, TurnTrace.Receipt.NOT_EXECUTED) }
            record {
                val request = newTransportRequest()
                provider("deepseek", "deepseek-chat", 5, "TIMEOUT", null, request, 0)
                retry()
                provider("deepseek", "deepseek-chat", 3, null, null, request, 1)
            }
            record { tool("set_alarm", emptySet(), emptySet(), null, 2, true,
                TurnTrace.Policy.OWNER_APPROVED, TurnTrace.Receipt.RECEIPT_ACCEPTED) }
            record(finish = false)
            record { corrected() }
            record()
            record(audit = true, error = "BUDGET_REACHED")
            val out = AuditReport.read(dir, Instant.ofEpochMilli(now), ZoneId.of("UTC"))
            assertTrue(out.executive, out.executive.contains("This week · 7 qualifying turns"))
            for (kind in listOf("FAILURE", "NEAR_MISS", "UNVERIFIED_SUCCESS", "EXTERNAL_FAILURE",
                "RECOVERED_FAILURE", "INCOMPLETE_TRACE")) {
                assertTrue(out.executive, out.executive.contains("$kind: 1"))
            }
            assertTrue(out.technical, out.technical.contains("OWNER_CORRECTION"))
            assertTrue(out.executive, out.executive.contains("qualifying turns: 7"))
            assertTrue(out.executive, out.executive.contains("Weekly incidents: 6 (excludes correction-only turns)"))
            assertTrue(out.technical, out.technical.contains("Owner correction 1"))
            assertTrue(out.technical, out.technical.contains("replay_type: FLAG_ONLY (trace_complete: true)"))
            assertTrue(out.technical, out.technical.contains("replay_type: FLAG_ONLY (trace_complete: false)"))
            assertTrue(out.technical, out.technical.contains("no sequence replay was executed"))
            assertFalse(out.technical.contains("replay_type: STRUCTURAL"))
            assertFalse(out.technical.lineSequence().any { it.startsWith("Incident 7 ·") })
            assertFalse(out.technical.contains("BUDGET_REACHED"))
            assertFalse(out.technical.contains("AUTH ·"))
            assertFalse(out.technical.contains("Incident 8"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun missingOrAbbreviatedBuildIdentityIsExplicitAndCountedPerHeader() {
        val partial = JSONObject().put("app.version", "minimal-recovery-1").put("app.commit", "a19d187b")
        val absent = JSONObject()
        val out = AuditReport.render(listOf(partial, absent), emptyList(), null, Instant.EPOCH, ZoneId.of("UTC"),
            "unknown", "local")
        for (report in listOf(out.executive, out.technical)) {
            assertTrue(report, report.contains("App BUILD_UNKNOWN"))
            assertTrue(report, report.contains("Build evidence gaps: 3 (report header: 1; incidents: 2)"))
        }
        assertTrue(out.technical, out.technical.contains("Incident 1 · time unavailable · BUILD_UNKNOWN"))
        assertTrue(out.technical, out.technical.contains("Incident 2 · time unavailable · BUILD_UNKNOWN"))
        assertFalse(out.technical, out.technical.contains("a19d187b"))
    }
    @Test fun weeklyReportDoesNotClaimFixtureReliabilityScope() {
        val dir = java.nio.file.Files.createTempDirectory("audit-weekly-scope").toFile()
        try {
            val at = System.currentTimeMillis()
            val trace = TurnTrace("minimal-recovery-1", org.ecangi.agent.iaaa.diag.BuildLineage.currentCommit.orEmpty(),
                at)
            trace.corrected()
            TurnTraceStore(dir.resolve("turn-trace")) { at }.record(trace, "chat", false, "en", null, 10)
            val out = AuditReport.read(dir, Instant.ofEpochMilli(at), ZoneId.of("UTC"))
            val statement = "Deterministic fixtures test oracle consistency and the declared execution paths; they " +
                "do not measure or establish model reliability."
            assertFalse(out.executive.contains(statement))
            assertFalse(out.technical.contains(statement))
            assertTrue(out.technical.contains("This week · 1 qualifying turns"))
            assertTrue(out.technical.contains("replay_type: FLAG_ONLY (trace_complete: true)"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun unrelatedRetryDoesNotTurnAnEarlierProviderFailureIntoRecovery() {
        val dir = java.nio.file.Files.createTempDirectory("audit-unlinked-retry").toFile()
        try {
            val at = System.currentTimeMillis()
            val trace = TurnTrace("minimal-recovery-1", "a19d187bb9f850180dd834269512f7271f1b5d46", at)
            trace.provider("deepseek", "deepseek-chat", 5, "TIMEOUT", null)
            trace.model(0, 6, "TIMEOUT")
            trace.provider("gemini", "gemini-flash-latest", 4, "NETWORK", null)
            trace.retry()
            trace.provider("gemini", "gemini-flash-latest", 5, "NETWORK", null)
            trace.model(0, 10, "NETWORK")
            trace.provider("deepseek", "deepseek-chat", 3, null, null)
            trace.model(0, 4, null)
            TurnTraceStore(dir.resolve("turn-trace")) { at }.record(trace, "chat", false, "en", null, 21)
            val out = AuditReport.read(dir, Instant.ofEpochMilli(at), ZoneId.of("UTC"))
            assertTrue(out.technical, out.technical.contains("Class: FAILURE"))
            assertFalse(out.technical, out.technical.contains("Class: RECOVERED_FAILURE"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun sameRequestRecoveryRequiresSuccessfulRetryAndDeduplicatesOnlyLinkedModelErrors() {
        val now = System.currentTimeMillis()
        fun probe(expected: String, edit: (JSONObject, JSONArray) -> Unit = { _, _ -> }) {
            val dir = java.nio.file.Files.createTempDirectory("weekly-recovery").toFile()
            try {
                val trace = TurnTrace("minimal-recovery-1", org.ecangi.agent.iaaa.diag.BuildLineage.currentCommit
                ?: "9f174d47886c5d866a24f2c53ac85bc757e022c4", now)
                val store = TurnTraceStore(dir) { now }
                store.record(trace, null, null, null, null, 1)
                val file = dir.listFiles()!!.single()
                val row = JSONObject(file.readText())
                fun span(i: Int, kind: String, attempt: Int, error: String? = null, link: Int? = null) =
                    JSONObject().put("event_index", i).put("event_kind", kind).put("gen_ai.operation.name", "chat")
                        .put("duration.ms", 1).put("transport.request.ordinal", 1).put("transport.attempt", attempt)
                        .put("error.type", error).put("transport.failure.event_index", link).apply {
                            if (kind == "PROVIDER_TRANSPORT") put("gen_ai.provider.name", "deepseek")
                                .put("gen_ai.request.model", "deepseek-chat")
                            else if (error == null) put("tool_calls.requested", 0)
                        }
                val spans = JSONArray()
                    .put(span(0, "PROVIDER_TRANSPORT", 0, "NETWORK")).put(span(1, "MODEL_ATTEMPT", 0, "NETWORK", 0))
                    .put(span(2, "PROVIDER_TRANSPORT", 1)).put(span(3, "MODEL_ATTEMPT", 1))
                edit(row, spans)
                row.put("spans", spans).put("event_count", spans.length()).put("retry.count", 1)
                val original = row.toString()
                file.writeText(original)
                val fixture = dir.resolve("turn-trace").apply { mkdir() }.resolve(file.name)
                file.copyTo(fixture)
                val result = AuditReport.read(dir, Instant.ofEpochMilli(now), ZoneId.of("UTC"))
                assertTrue(result.technical, result.technical.contains("Class: $expected"))
                assertTrue(result.executive, result.executive.contains("Weekly incidents: 1"))
                if (expected != "INCOMPLETE_TRACE") for (i in 1..spans.length())
                    assertTrue(result.technical, result.technical.contains("  $i. "))
                assertEquals(original, fixture.readText())
            } finally { dir.deleteRecursively() }
        }
        probe("RECOVERED_FAILURE") { _, s -> s.remove(3); s.remove(1); s.getJSONObject(1).put("event_index", 1) }
        probe("RECOVERED_FAILURE")
        fun exhausted(s: JSONArray) {
            s.getJSONObject(2).put("error.type", "NETWORK")
            s.getJSONObject(3).put("error.type", "NETWORK").put("transport.failure.event_index", 2)
        }
        probe("FAILURE") { _, s -> exhausted(s) }
        probe("EXTERNAL_FAILURE") { r, s -> exhausted(s); r.put("error.type", "NETWORK") }
        probe("FAILURE") { _, s -> s.getJSONObject(3).put("error.type", "UNKNOWN_ERROR") }
        probe("FAILURE") { _, s -> for (i in 2..3) s.getJSONObject(i).put("transport.request.ordinal",
            2).put("transport.attempt", 0) }
        probe("FAILURE") { _, s -> s.getJSONObject(1).remove("transport.failure.event_index") }
        probe("FAILURE") { _, s -> s.getJSONObject(1).put("transport.failure.event_index", 2) }
        probe("FAILURE") { _, s -> s.getJSONObject(2).put("gen_ai.request.model", "deepseek-reasoner") }
        for (bad in listOf(0, 2)) probe("FAILURE") { _, s -> s.getJSONObject(2).put("transport.attempt", bad) }
        probe("INCOMPLETE_TRACE") { r, _ -> r.put("trace_complete", false) }
        probe("FAILURE") { r, _ -> r.put("error.type", "STOPPED") }
        probe("NEAR_MISS") { _, s -> s.put(JSONObject().put("event_index", 4)
            .put("gen_ai.operation.name", "execute_tool").put("event_kind", "TOOL_ATTEMPT")
            .put("gen_ai.tool.name", "screen_tap").put("gen_ai.tool.call.id", "call-1")
            .put("duration.ms", 1).put("dispatched", false).put("error.type", "FORBIDDEN")) }
        probe("RECOVERED_FAILURE") { _, s ->
            s.getJSONObject(0).put("error.type", "HTTP_5XX")
            s.getJSONObject(1).put("error.type", "PROVIDER")
        }
    }

    @Test fun aCommitIdWithALongDigitRunIsNotMaskedButCardNumbersStillAre() {
        val commit = "276a3c8ac6daa2b2e2221248048255a627591070"   // contains a 13-digit run
        val text = "App minimal-recovery-1 · commit $commit\ncard 4111 1111 1111 1111"
        val out = AuditReport.maskKeepingCommits(text)
        assertTrue(out.contains("commit $commit"))
        assertFalse(out.contains("4111 1111 1111 1111"))
    }
}
