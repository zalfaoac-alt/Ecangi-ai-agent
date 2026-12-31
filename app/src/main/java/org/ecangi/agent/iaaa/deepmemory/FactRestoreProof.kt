package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.FactStore.Fact
import org.ecangi.agent.iaaa.deepmemory.FactStore.Status
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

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
    private fun scope(f: Fact) = h(f.project)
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
    private fun scopeMatches(a: Fact, b: Fact) = ChatProject.sameScope(a.project, b.project)

    /** More than a day ahead of this phone: a wrong clock. Such a time may not be stored, so it cannot be compared. */
    private fun ahead(time: Long) = time - java.util.concurrent.TimeUnit.DAYS.toMillis(1) > System.currentTimeMillis()

    private fun exact(f: Fact, i: Fact): Boolean =
        f.text == i.text && f.kind == i.kind && (f.updated == i.updated || ahead(i.updated)) && !ahead(f.updated) &&
            f.status == i.status && f.trashed == i.trashed && scopeMatches(f, i) &&
            governed(f) == governed(i) &&
            i.history.filterNot { SecretFilter.isSecret(it.text) }.all { old ->
                f.history.any { it.text == old.text && (it.at == old.at || ahead(old.at) && !ahead(it.at)) } }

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
        return Comparison(here, baseline).check(input)
    }

    /** Verification state for one comparison. No state is shared with other restores or the merge implementation. */
    private class Comparison(private val here: List<Fact>, private val baseline: JSONObject) {
        private val byId = here.associateBy { it.id }
        private val touched = HashSet<String>()
        private val considered = HashSet<String>()
        private val ownerCorrections = HashMap<String, Fact>()
        private var restored = 0
        private var preserved = 0
        private var excluded = 0
        private var missing = 0
        private val doubtful = ArrayList<Fact>()

        fun check(input: JSONArray): Counts {
            val all = List(input.length()) { FactStore.decode(input.getJSONObject(it)) }
            all.forEach(::incoming)
            val cases = FactRestoreCases(here, all.filterNot(::excluded), Before(baseline))
            doubtful.forEach { if (cases.lawful(it)) preserved++ else missing++ }
            verifyLocal(cases)
            return Counts(restored, preserved, excluded, missing)
        }

        private fun excluded(i: Fact) = SecretFilter.isSecret(i.text) || FactStore.isCredentialSlot(i.slot)

        private fun incoming(i: Fact) {
            if (excluded(i)) {
                excluded++
                return
            }
            val before = lookup(baseline, "facts", i.id)
            considered += i.id
            val final = byId[i.id]
            if (before != null) existing(i, final, before) else newFact(i, final)
        }

        private fun existing(i: Fact, final: Fact?, before: String) {
            if (lookup(baseline, "factScope", i.id).isNullOrBlank() ||
                lookup(baseline, "factState", i.id).isNullOrBlank()) {
                missing++
                return
            }
            val oldConfirmed = lookup(baseline, "factState", i.id) == "CONFIRMED:false"
            val newer = i.updated > before.substringAfterLast(':').toLong()
            val kept = final != null && retained(final, baseline) &&
                (final.erased || scopeMatches(final, i)) &&
                (final.erased || sameWording(final, i) || final.history.any { it.text == i.text })
            when {
                ahead(i.updated) -> if (final != null && retained(final, baseline)) preserved++ else missing++
                final != null && oldConfirmed && inferred(i) && !i.trashed && newer ->
                    if (authorityPreserved(final, i, here, baseline)) preserved++ else doubtful += i
                final != null && newer && exact(final, i) -> {
                    touched += final.id
                    if (i.status == Status.CONFIRMED && !i.trashed) ownerCorrections[final.id] = final
                    restored++
                }
                !newer && kept -> preserved++
                else -> doubtful += i
            }
        }

        private fun newFact(i: Fact, final: Fact?) {
            when {
                final != null && exact(final, i) -> { touched += final.id; restored++ }
                here.any { it.id in touched && scopeMatches(it, i) && exact(it, i) } -> preserved++
                // The deletion must be in the same scope; a tombstone in another project is not proof.
                here.any { it.trashed && scopeMatches(it, i) && sameWording(it, i) && retained(it, baseline) } ->
                    preserved++
                else -> compatible(i)
            }
        }

        private fun compatible(i: Fact) {
            val matches = here.filter { compatibleWording(it, i) && lookup(baseline, "facts", it.id) != null }
            val unchanged = matches.firstOrNull { retained(it, baseline) }
            val strengthened = matches.firstOrNull { strengthens(it, i) }
            when {
                strengthened != null -> { touched += strengthened.id; restored++ }
                unchanged != null -> preserved++
                else -> doubtful += i
            }
        }

        private fun strengthens(f: Fact, i: Fact): Boolean =
            scopeMatches(f, i) && i.status == Status.CONFIRMED && f.status == Status.CONFIRMED &&
                lookup(baseline, "factWords", f.id) == words(i) &&
                lookup(baseline, "factScope", f.id) == scope(f) &&
                lookup(baseline, "factState", f.id) == "PROVISIONAL:false" &&
                (f.updated >= i.updated || ahead(i.updated)) && f.source == i.source && f.origin == i.origin

        // What was present only on this phone cannot be represented by an incoming record.
        private fun verifyLocal(cases: FactRestoreCases) {
            val ids = baseline.optJSONObject("facts")?.keys() ?: return
            for (id in ids) {
                if (id in considered || id in touched) continue
                val final = byId[id]
                val lawfulSettlement = lawfullySettled(final, id)
                val retainedLocally = final != null && retained(final, baseline)
                if (!retainedLocally && !lawfulSettlement && (final == null || !cases.explained(final))) missing++
            }
        }

        private fun lawfullySettled(final: Fact?, id: String): Boolean {
            val parent = final?.let { ownerCorrections[it.contradicts] }
            return final != null && parent != null && settledBy(final, parent, id, baseline)
        }
    }

    /** The checkpoint as [FactRestoreCases] asks it. */
    private class Before(private val b: JSONObject) : FactRestoreCases.Base {
        override fun updated(id: String) = lookup(b, "facts", id)?.substringAfterLast(':')?.toLongOrNull()
        override fun state(id: String) = lookup(b, "factState", id)
        override fun saidBefore(id: String, f: Fact) = lookup(b, "factWords", id) == words(f)
        override fun retained(f: Fact) = retained(f, b)
        override fun settled(f: Fact, by: Fact) = f.contradicts == by.id && settledBy(f, by, f.id, b)
        override fun ahead(time: Long) = FactRestoreProof.ahead(time)
    }

    /** A doubt of this phone that his own newer word about the same matter has answered. */
    private fun settledBy(final: Fact, parent: Fact, id: String, baseline: JSONObject): Boolean {
        val state = final.status == Status.SUPERSEDED && !final.trashed &&
            lookup(baseline, "factState", id) == "CONTRADICTED:false"
        val stableIdentity = scopeMatches(final, parent) && lookup(baseline, "factIdentity", id) == identity(final) &&
            final.updated == parent.updated
        return state && stableIdentity && lookup(baseline, "factMeta", id)?.split(',')?.let {
            it.first() == governed(final) && versions(final).containsAll(it.drop(1))
        } == true
    }
}
