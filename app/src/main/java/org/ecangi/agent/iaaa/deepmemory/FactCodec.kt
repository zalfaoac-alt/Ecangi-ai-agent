package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject
import org.ecangi.agent.iaaa.deepmemory.FactStore.Fact
import org.ecangi.agent.iaaa.deepmemory.FactStore.Kind
import org.ecangi.agent.iaaa.deepmemory.FactStore.Status
import org.ecangi.agent.iaaa.deepmemory.FactStore.Version

/** Stable serialization shared by local storage and encrypted transfer; preserves provenance. */
internal object FactCodec {
    fun encode(f: Fact): JSONObject = JSONObject().put("id", f.id).put("text", f.text).put("kind", f.kind.name)
        .put("created", f.created).put("updated", f.updated).put("trashed", f.trashed).put("source", f.source)
        .put("status", f.status.name).put("sensitive", f.sensitive).put("project", f.project).put("contradicts", f.contradicts).put("slot", f.slot)
        .put("origin", f.origin)
        .put("history", JSONArray().apply { f.history.forEach { put(JSONObject().put("text", it.text).put("at", it.at)) } })

    fun decode(o: JSONObject): Fact = decode(o, legacyLocalFile = false)

    internal fun decode(o: JSONObject, legacyLocalFile: Boolean): Fact {
        // Only the original local array format predates the status field.
        // A written but unknown state, or a statusless import, is never evidence of confirmation.
        val status = if (legacyLocalFile && !o.has("status")) Status.CONFIRMED else {
            val stored = o.opt("status") as? String
            Status.values().firstOrNull { it.name == stored } ?: Status.PROVISIONAL
        }
        val h = o.optJSONArray("history") ?: JSONArray()
        return Fact(o.getString("id"), o.getString("text"),
            runCatching { Kind.valueOf(o.optString("kind")) }.getOrDefault(Kind.FACT),
            o.optLong("created"), o.optLong("updated"),
            (0 until h.length()).map { Version(h.getJSONObject(it).getString("text"), h.getJSONObject(it).optLong("at")) },
            o.optBoolean("trashed"), o.optString("source", "chat"),
            status,
            o.optBoolean("sensitive"), o.optString("project"), o.optString("contradicts"), o.optString("slot"), o.optString("origin"))
    }
}
