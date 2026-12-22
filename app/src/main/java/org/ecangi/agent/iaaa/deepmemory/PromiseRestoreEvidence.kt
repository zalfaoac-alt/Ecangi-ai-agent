package org.ecangi.agent.iaaa.deepmemory

import java.security.MessageDigest
import org.ecangi.agent.iaaa.promises.PromiseIdentity
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.json.JSONArray
import org.json.JSONObject

internal object PromiseRestoreEvidence {
    data class Check(val restored: Int, val preserved: Int, val missing: Int)

    private fun digest(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun identity(row: PromiseRecord) = digest(PromiseStore.restoreIdentity(row))

    private fun sourceIdentity(row: PromiseRecord) = digest(PromiseIdentity.restoreSourceIdentity(row))

    private fun content(row: PromiseRecord): String {
        val json = PromiseStore.encode(listOf(row)).getJSONObject(0)
        return digest(JSONArray(json.keys().asSequence().sorted().map { key ->
            JSONArray().put(key).put(json.get(key))
        }.toList()).toString())
    }

    fun capture(rows: List<PromiseRecord>) = JSONObject().apply {
        rows.forEach { row ->
            put(row.id, JSONObject().put("identity", identity(row))
                .put("source", sourceIdentity(row)).put("content", content(row)))
        }
    }

    fun verify(incoming: List<PromiseRecord>, actual: List<PromiseRecord>, baseline: JSONObject?): Check {
        if (incoming.isEmpty()) return Check(0, 0, 0)
        return if (baseline == null) Check(0, 0, incoming.size) else verifyBaseline(incoming, actual, baseline)
    }

    private fun verifyBaseline(incoming: List<PromiseRecord>, actual: List<PromiseRecord>, baseline: JSONObject): Check {
        val before = baseline.keys().asSequence().associateWith { baseline.getJSONObject(it) }
        val now = actual.associateBy { it.id }.mapValues { content(it.value) }
        // An older checkpoint lacks the updated keys. Derive them only from records proved unchanged.
        val unchanged = actual.filter { now[it.id] == before[it.id]?.optString("content") }
        val aliases = unchanged.associateBy(::identity)
        val sources = unchanged.associateBy(::sourceIdentity)
        val missing = before.filter { (id, row) -> now[id] != row.getString("content") }.keys.toMutableSet()
        var restored = 0
        var preserved = 0
        for (row in incoming) {
            val local = row.id.takeIf(before::containsKey) ?: sources[sourceIdentity(row)]?.id
                ?: aliases[identity(row)]?.id
            if (local != null) {
                if (local !in missing) preserved++
            } else if (now[row.id] == content(row)) restored++
            else missing += row.id
        }
        return Check(restored, preserved, missing.size)
    }
}
