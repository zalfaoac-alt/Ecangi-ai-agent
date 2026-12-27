package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.FactStore.Fact
import org.ecangi.agent.iaaa.deepmemory.FactStore.Status
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

/** Independently checks fact authority, scope and baseline retention; it never calls FactMerge. */
internal object FactRestoreProof {
    data class Counts(val restored: Int, val preserved: Int, val excluded: Int, val missing: Int)
    private fun h(vararg parts: Any?): String {
        val digest = MessageDigest.getInstance("SHA-256")
        parts.forEach { part ->
            val bytes = part.toString().toByteArray(Charsets.UTF_8)
            digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
            digest.update(bytes)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    private fun content(f: Fact) = h(f.text, f.kind, f.updated, f.trashed, f.status)
    private fun governed(f: Fact) = h(f.source, f.origin, f.sensitive, f.slot, f.contradicts)
    private fun versions(f: Fact) = f.history.map { h(it.text, it.at) }
    private fun words(f: Fact) = h(FactStore.norm(f.text))
    private fun scope(f: Fact) = h(f.project.replace(Regex("\\s+"), " ").trim().lowercase(Locale.ROOT))
    private fun identity(f: Fact) = h(f.text, f.kind, f.created, f.trashed, f.project)
    private fun status(f: Fact) = f.status.name + ":" + f.trashed

    fun capture(o: JSONObject, facts: List<Fact>) {
        fun put(key: String, value: (Fact) -> String) {
            o.put(key, JSONObject().apply { facts.forEach { put(it.id, value(it)) } })
        }
        put("facts") { content(it) + ":" + it.updated }
        // Preserve old checkpoint keys; newer proofs additionally bind every record to its own scope and authority.
        o.put("factTexts", JSONObject().apply { facts.forEach { put(words(it), "1") } })
        put("factMeta") { (listOf(governed(it)) + versions(it)).joinToString(",") }
        put("factScope", ::scope)
        put("factWords", ::words)
        put("factState", ::status)
        put("factIdentity", ::identity)
    }

    private fun lookup(b: JSONObject, section: String, id: String): String? =
        b.optJSONObject(section)?.let { it.optString(id).takeIf { _ -> it.has(id) } }

    private fun retained(f: Fact, b: JSONObject): Boolean {
        val before = lookup(b, "facts", f.id) ?: return false
        return content(f) == before.substringBeforeLast(':') &&
            lookup(b, "factScope", f.id) == scope(f) && lookup(b, "factState", f.id) != null &&
            lookup(b, "factMeta", f.id)?.split(',')?.let {
                it.first() == governed(f) && versions(f).containsAll(it.drop(1))
            } != false
    }

    private fun sameWording(a: Fact, b: Fact) = words(a) == words(b)
    private fun scopeMatches(a: Fact, b: Fact) = ChatProject.same(a.project, b.project)
    private fun exact(f: Fact, i: Fact): Boolean =
        f.text == i.text && f.kind == i.kind && f.updated == i.updated &&
            f.status == i.status && f.trashed == i.trashed && scopeMatches(f, i) &&
            governed(f) == governed(i) &&
            versions(f).containsAll(i.history.filterNot { SecretFilter.isSecret(it.text) }.map { h(it.text, it.at) })

    private fun compatibleWording(f: Fact, i: Fact): Boolean =
        !f.trashed && !i.trashed && sameWording(f, i) &&
            (scopeMatches(f, i) || f.project.isEmpty()) &&
            (i.status != Status.CONFIRMED || f.status == Status.CONFIRMED)

    private fun inferred(f: Fact) = f.status == Status.PROVISIONAL || f.status == Status.CONTRADICTED

    /** A new guessed value may not overwrite the confirmed baseline. It must be retained beside it instead. */
    private fun authorityPreserved(existing: Fact, i: Fact, here: List<Fact>, b: JSONObject): Boolean =
        retained(existing, b) && existing.status == Status.CONFIRMED && !existing.trashed && scopeMatches(existing, i) &&
            (sameWording(existing, i) || here.any {
                it.contradicts == existing.id && !it.trashed && it.status == Status.CONTRADICTED &&
                    sameWording(it, i) && scopeMatches(it, existing) && it.updated == i.updated && it.source == i.source
            })

    fun check(input: JSONArray, store: FactStore, baseline: JSONObject): Counts {
        check(store.healthy()) { "facts unreadable" }
        val here = store.all(includeTrashed = true)
        check(store.healthy()) { "facts unreadable" }
        val byId = here.associateBy { it.id }
        val touched = HashSet<String>()
        val considered = HashSet<String>()
        val ownerCorrections = HashMap<String, Fact>()
        var restored = 0
        var preserved = 0
        var excluded = 0
        var missing = 0
        for (n in 0 until input.length()) {
            val i = FactStore.decode(input.getJSONObject(n))
            if (SecretFilter.isSecret(i.text)) { excluded++; continue }
            val before = lookup(baseline, "facts", i.id)
            considered += i.id
            val final = byId[i.id]
            if (before != null) {
                if (lookup(baseline, "factScope", i.id).isNullOrBlank() ||
                    lookup(baseline, "factState", i.id).isNullOrBlank()) { missing++; continue }
                val oldConfirmed = lookup(baseline, "factState", i.id) == "CONFIRMED:false"
                val newer = i.updated > before.substringAfterLast(':').toLong()
                val kept = final != null && retained(final, baseline) &&
                    (final.erased || scopeMatches(final, i)) &&
                    (final.erased || sameWording(final, i) || final.history.any { it.text == i.text })
                when {
                    final != null && oldConfirmed && inferred(i) && !i.trashed && newer ->
                        if (authorityPreserved(final, i, here, baseline)) preserved++ else missing++
                    final != null && newer && exact(final, i) -> {
                        touched += final.id
                        if (i.status == Status.CONFIRMED && !i.trashed) ownerCorrections[final.id] = final
                        restored++
                    }
                    !newer && kept -> preserved++
                    else -> missing++
                }
                continue
            }
            if (final != null && exact(final, i)) { touched += final.id; restored++; continue }
            val duplicate = here.any { it.id in touched && scopeMatches(it, i) && exact(it, i) }
            if (duplicate) { preserved++; continue }
            // Same-scope deletion may intentionally win, but a tombstone in another project cannot prove retention.
            val tombstone = here.firstOrNull { it.trashed && scopeMatches(it, i) && sameWording(it, i) && retained(it, baseline) }
            if (tombstone != null) { preserved++; continue }
            val matches = here.filter { compatibleWording(it, i) && lookup(baseline, "facts", it.id) != null }
            val unchanged = matches.firstOrNull { retained(it, baseline) }
            val strengthened = matches.firstOrNull { f ->
                scopeMatches(f, i) && i.status == Status.CONFIRMED && f.status == Status.CONFIRMED &&
                    lookup(baseline, "factWords", f.id) == words(i) &&
                    lookup(baseline, "factScope", f.id) == scope(f) &&
                    lookup(baseline, "factState", f.id) == "PROVISIONAL:false" &&
                    f.updated >= i.updated && f.source == i.source && f.origin == i.origin
            }
            when {
                strengthened != null -> { touched += strengthened.id; restored++ }
                unchanged != null -> preserved++
                else -> missing++
            }
        }
        // Check what was present only on this phone, too; no incoming record can stand in for a missing local ID.
        baseline.optJSONObject("facts")?.keys()?.forEach { id ->
            if (id !in considered && id !in touched) {
                val final = byId[id]
                val parent = final?.let { ownerCorrections[it.contradicts] }
                val lawfulSettlement = final != null && parent != null &&
                    final.status == Status.SUPERSEDED && !final.trashed && scopeMatches(final, parent) &&
                    lookup(baseline, "factState", id) == "CONTRADICTED:false" &&
                    lookup(baseline, "factIdentity", id) == identity(final) && final.updated == parent.updated &&
                    lookup(baseline, "factMeta", id)?.split(',')?.let {
                        it.first() == governed(final) && versions(final).containsAll(it.drop(1))
                    } == true
                if (final?.let { retained(it, baseline) } != true && !lawfulSettlement) missing++
            }
        }
        return Counts(restored, preserved, excluded, missing)
    }
}
