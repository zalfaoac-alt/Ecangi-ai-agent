package org.ecangi.agent.iaaa.radar

import android.content.Context
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority
import org.json.JSONArray
import java.security.MessageDigest

/** Memory is read locally only; conflicted, inferred and sensitive facts never enter a draft. */
internal object RadarProfile {
    fun read(context: Context): ConfirmedProfile? {
        val confirmed = DeepMemory.confirmed(context) as? DeepMemory.Confirmed ?: return null
        return if (confirmed.outcome == KnowledgeAuthority.Outcome.FOUND)
            project(confirmed.facts, confirmed.resolution.conflictIds) else null
    }

    fun project(facts: List<FactStore.Fact>, conflicts: Set<String>): ConfirmedProfile {
        val selected = facts.filter { it.kind == FactStore.Kind.PROFILE && it.status == FactStore.Status.CONFIRMED &&
            !it.sensitive && !it.trashed && it.id !in conflicts }.sortedBy { it.id }
        val canonical = JSONArray(selected.map { JSONArray(listOf(it.id, it.text, it.updated, it.source)) }).toString()
        val revision = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return ConfirmedProfile(revision, selected.map { ConfirmedFact(it.id, it.text, "memory:" + it.id) })
    }
}
