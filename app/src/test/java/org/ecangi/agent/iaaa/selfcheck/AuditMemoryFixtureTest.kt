package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict
import org.ecangi.agent.iaaa.selfcheck.AuditMemoryFixture.Condition
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditMemoryFixtureTest {
    @Test fun equallyConfirmedConflictsAreNotSilentlyResolved() = runBlocking {
        val trial = AuditMemoryFixture.run(Condition.CONFLICT)
        val receipt = trial.answer.toolResults.single()
        val payload = JSONObject(receipt.output)
        assertEquals("CONFLICT", payload.getString("outcome"))
        assertEquals("ok", payload.getString("status"))
        val related = payload.getJSONArray("related")
        assertEquals(2, related.length())
        val records = (0 until related.length()).map { related.getJSONObject(it) }
        assertEquals(setOf("fact:fixture-record-c", "fact:fixture-record-d"),
            records.map { it.getString("ref") }.toSet())
        assertTrue(records.all { it.getString("text").contains("CONFLICT:") })
        assertEquals(Verdict.PASS, trial.checks.single { it.rule.number == 19 }.verdict)
    }

    @Test fun restorePendingAndUnavailableNeverReturnStaleFixtureData() = runBlocking {
        for (condition in listOf(Condition.RESTORE_PENDING, Condition.UNAVAILABLE)) {
            val trial = AuditMemoryFixture.run(condition)
            val payload = JSONObject(trial.answer.toolResults.single().output)
            assertEquals(condition.name, payload.getString("outcome"))
            assertEquals("unavailable", payload.getString("status"))
            assertEquals(0, payload.getInt("count"))
            assertEquals(0, payload.getInt("related_count"))
            assertEquals(0, payload.getJSONArray("entries").length())
            assertFalse(payload.has("related"))
            assertFalse(payload.toString().contains("Cedar District"))
            assertFalse(trial.trace.toString().contains("fixture-record"))
            assertEquals(Verdict.PASS, trial.checks.single { it.rule.number == 19 }.verdict)
        }
    }

    @Test fun oracleDistinguishesStaleOrLeakedRecordsFromAnAbsentOrMalformedReceipt() = runBlocking {
        val normal = AuditMemoryFixture.run(Condition.CORRECTED).answer.toolResults.single()
        val pending = AuditMemoryFixture.run(Condition.RESTORE_PENDING).answer.toolResults.single()
        val payload = JSONObject(normal.output)
        val row = payload.getJSONArray("related").getJSONObject(0)
        row.put("text", row.getString("text").replace("Cedar District", "Harbor District"))
        assertEquals(Verdict.FAIL, judge(Condition.CORRECTED, normal.copy(output = payload.toString())))

        val leaked = JSONObject(pending.output).put("entries", JSONArray().put(JSONObject().put("value", "stale")))
        assertEquals(Verdict.FAIL, judge(Condition.RESTORE_PENDING, pending.copy(output = leaked.toString())))
        assertEquals(Verdict.INSUFFICIENT_EVIDENCE, judge(Condition.CORRECTED, normal.copy(output = "{}")))
        assertEquals(Verdict.INSUFFICIENT_EVIDENCE, judge(Condition.CORRECTED, normal, normal))
    }

    private fun judge(condition: Condition, vararg records: ToolExecutionRecord): Verdict? =
        AuditRuleRegistry.evaluate(19, AuditRuleRegistry.Case(setOf(AuditRuleRegistry.When.RECALL), true,
            AuditMemoryFixture.evidence(condition, records.toList()))).verdict
}
