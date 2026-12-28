package org.ecangi.agent.iaaa.selfcheck

import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority
import org.ecangi.agent.iaaa.deepmemory.MemorySearch
import org.ecangi.agent.iaaa.tools.RecallNativeTool
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.time.Instant
import java.util.UUID

/** R19 covers native recall receipts for isolated, in-memory records, not the Android vault or model summaries. */
internal object AuditMemoryFixture {
    enum class Condition { CORRECTED, CONFLICT, RESTORE_PENDING, UNAVAILABLE }
    private const val query = "fixture studio"
    private const val earlier = "The fixture studio is in Harbor District."
    private const val current = "The fixture studio is in Cedar District."
    private const val alternative = "The fixture studio is in Olive District."
    private val day = Instant.parse("2026-12-10T12:00:00Z").toEpochMilli()
    private data class Reference(val outcome: String, val facts: Map<String, String> = emptyMap()) {
        val blocked: Boolean get() = outcome == "RESTORE_PENDING" || outcome == "UNAVAILABLE"
    }

    private fun reference(condition: Condition): Reference = when (condition) {
        Condition.CORRECTED -> Reference("FOUND", mapOf(
            "fact:fixture-record-c" to "$current [fact:fixture-record-c · confirmed by the owner · source owner · 2026-12-10"))
        Condition.CONFLICT -> Reference("CONFLICT", mapOf(
            "fact:fixture-record-c" to "$current [fact:fixture-record-c · CONFLICT:",
            "fact:fixture-record-d" to "$alternative [fact:fixture-record-d · CONFLICT:"))
        Condition.RESTORE_PENDING -> Reference("RESTORE_PENDING")
        Condition.UNAVAILABLE -> Reference("UNAVAILABLE")
    }

    suspend fun run(condition: Condition, budget: AuditExecutor.ScenarioBudget? = null): AuditExecutor.Evidence {
        // Never read or seed the owner's memory, installer, or vault. The injected typed path uses only these fixture
        // rows.
        val unused = File(System.getProperty("java.io.tmpdir"), "eagle-recall-fixture-${UUID.randomUUID()}")
        val memory = SovereignMemory(MemoryStore(File(unused, "sovereign_memory.json")),
            MemoryStore(File(unused, "sovereign_memory_trash.json")))
        val tool = RecallNativeTool(memory, retrieve = { requested -> retrieve(requested, condition) })
        val args = JSONObject().put("query", query)
        val fixture = AuditExecutor.fixture(listOf(
            ModelTurn(null, listOf(NativeToolCall("fixture-recall", "recall", args.toString()))),
            ModelTurn("The fixture retrieval returned.")
        ), listOf(tool), mapOf("recall" to ToolPermission.READ_ONLY))
        return fixture.runFixtureEvidence("Recall the fixture studio location.", null, emptySet(), budget = budget,
            memory = condition)
    }

    private fun retrieve(requested: String, condition: Condition): MemorySearch.Retrieval {
        val facts = buildList {
            add(row("fixture-record-old", earlier, FactStore.Status.SUPERSEDED, day - 86_400_000))
            add(row("fixture-record-c", current, FactStore.Status.CONFIRMED, day))
            if (condition == Condition.CONFLICT) add(row("fixture-record-d", alternative, FactStore.Status.CONFIRMED, day))
        }
        val items = facts.map { MemorySearch.Item(MemorySearch.Kind.FACT, it.text, "fact:${it.id}") }
        val result = MemorySearch.rank(requested, items, facts, KnowledgeAuthority.resolve(facts), KnowledgeAuthority.Health())
        return when (condition) {
            // Deliberately attach stale fixture rows. The real recall dispatcher must discard them despite the adapter.
            Condition.UNAVAILABLE, Condition.RESTORE_PENDING -> result.copy(outcome = KnowledgeAuthority.Outcome.valueOf(condition.name),
                notes = listOf(SovereignMemory.Entry("fixture-note", query, current, day)))
            else -> result
        }
    }

    private fun row(id: String, text: String, status: FactStore.Status, at: Long) =
        FactStore.Fact(id, text, FactStore.Kind.FACT, at, at, status = status, source = "owner", slot = "fixture-studio-location")

    /** The fixed reference is independent of the ranker. Missing/truncated evidence is distinct from a known mismatch. */
    fun evidence(condition: Condition, records: List<ToolExecutionRecord>): AuditRuleRegistry.Proof.MemoryRecall =
        AuditRuleRegistry.Proof.MemoryRecall(matches(reference(condition), records))

    private fun matches(expected: Reference, records: List<ToolExecutionRecord>): Boolean? {
        val receipt = records.singleOrNull { it.name == "recall" && it.transportSuccess } ?: return null
        val o = try {
            val parser = JSONTokener(receipt.output)
            (parser.nextValue() as? JSONObject)?.takeIf { parser.nextClean() == '\u0000' }
        } catch (_: JSONException) { null } ?: return null
        val outcome = o.opt("outcome") as? String ?: return null
        val status = o.opt("status") as? String ?: return null
        if (outcome != expected.outcome || status != (if (expected.blocked) "unavailable" else "ok")) return false
        val count = o.opt("count") as? Number ?: return null
        val relatedCount = o.opt("related_count") as? Number ?: return null
        val entries = o.optJSONArray("entries") ?: return null
        if (count.toDouble() != 0.0 || entries.length() != 0 || relatedCount.toDouble() != expected.facts.size.toDouble()) return false
        val note = o.opt("note") as? String ?: return null
        if (!note.startsWith("MEMORY STATUS: $outcome — ")) return false
        val related = o.optJSONArray("related")
        if (related == null) return if (o.has("related") || expected.facts.isNotEmpty()) null else true
        if (related.length() != expected.facts.size) return false
        val observed = HashSet<String>()
        for (i in 0 until related.length()) {
            val row = related.optJSONObject(i) ?: return null
            val id = row.opt("ref") as? String ?: return null
            val text = row.opt("text") as? String ?: return null
            val kind = row.opt("kind") as? String ?: return null
            val prefix = expected.facts[id] ?: return false
            if (!observed.add(id) || kind != "fact" || !text.startsWith(prefix) || !text.endsWith("]")) return false
        }
        return observed == expected.facts.keys
    }
}
