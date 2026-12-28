package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.projects.ProjectMerge
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.json.JSONArray

/** Shared accounting of a restore comparison, not a storage mutation. */
internal class RestoreTally {
    var restored = 0
    var preserved = 0
    var excluded = 0
    val missing = linkedMapOf<String, Int>()

    fun miss(section: String) { missing[section] = (missing[section] ?: 0) + 1 }
    fun section(name: String, block: () -> Unit) = runCatching(block).onFailure {
        val cause = if (it is RestoreDigests.AmbiguousLegacy) "legacy digest ambiguous" else "unreadable"
        missing["$name $cause"] = 1
    }
}

/** Verify both imported data and records present before the restore. */
internal class RestoreComparison(
    private val input: MemoryRestoreInput,
    private val a: MemoryRestoreVerification.Actual,
    private val b: MemoryRestoreVerification.Baseline
) {
    private val digests = RestoreDigests.forBaseline(b.o)
    private val tally = RestoreTally()
    private val projectProof = RestoreProjectProof(digests)

    fun compare(left: () -> String): MemoryRestoreVerification.Result {
        facts()
        summaries()
        conversations()
        projects()
        notes()
        RestoreExtrasComparison(input, a, b, digests, tally).compare()
        return MemoryRestoreVerification.Result(tally.restored, tally.preserved, tally.excluded,
            tally.missing.map { (k, n) -> "$k ($n)" }, left())
    }

    private fun facts() = with(tally) {
        section("facts") {
            val proof = FactRestoreProof.check(input.facts, a.facts, b.o)
            restored += proof.restored
            preserved += proof.preserved
            excluded += proof.excluded
            if (proof.missing > 0) missing["facts"] = proof.missing
        }
    }

    private fun summaries() = with(tally) {
        section("summaries") {
            input.summaries.keys().forEach { k ->
                val inc = input.summaries.getJSONObject(k)
                val before = b.get("summaries", k)
                // C4-AUD-08: the policy copy (secrets masked) must be here; a masked copy is an intentional exclusion.
                val policy = BackupSecretValues.text(inc.getString("text"))
                val finalRow = a.summaries.optJSONObject(k)
                val now = finalRow?.let { it.optInt("covered").toString() + ":" + digests.hash(it.optString("text")) }
                val nowPrefix = (finalRow?.opt("prefix") as? String)?.let { digests.hash(it) }
                if (before == null || before.substringBefore(':').toInt() < inc.getInt("covered")) {
                    val expectedPrefix = (inc.opt("prefix") as? String)?.let { digests.hash(it) }
                    if (now != inc.getInt("covered").toString() + ":" + digests.hash(policy) || nowPrefix != expectedPrefix) miss("summaries")
                    else if (policy != inc.getString("text")) excluded++ else restored++
                } else if (now == before && (!b.o.has("summaryPrefixes") || nowPrefix == b.get("summaryPrefixes", k)))
                    preserved++ else miss("summaries")
            }
            preserveLocalSummaries()
        }
    }

    private fun conversations() = with(tally) {
        section("conversations") {
            val proof = ConversationRestoreProof.check(input.sessions, a.sessions, b.o)
            restored += proof.restored
            preserved += proof.preserved
            if (proof.sessionsMissing > 0) missing["conversations"] = proof.sessionsMissing
            if (proof.messagesMissing > 0) missing["conversation messages"] = proof.messagesMissing
        }
    }

    private fun projects() = with(tally) {
        section("projects") {
            val here = a.projects.associateBy { it.id }
            val incoming = mutableListOf<ProjectStore.Project>()
            for (i in 0 until input.projects.length()) {
                val p = ProjectStore.privacy(ProjectStore.decode(input.projects.getJSONObject(i)))
                incoming += p
                val fin = here[p.id] ?: run { miss("projects"); null } ?: continue
                val before = b.get("projects", p.id)
                val newer = before == null || p.updated > before.substringAfterLast(':').toLong()
                val sides = b.get("projectFields", p.id)?.split(',')
                val whole = projectProof.matches(p, fin, before, sides)
                if (!whole) miss("projects") else if (newer) restored++ else preserved++
                p.entries.forEach { e ->
                    val fe = fin.entries.firstOrNull { it.id == e.id }
                    val be = b.get("entries", digests.hash(p.id, e.id))
                    val was = b.get("entryStates", digests.hash(p.id, e.id))?.let(ProjectStore.ActionState::valueOf)
                    if (fe == null || (was != null && ProjectMerge.rank(fe.state) < ProjectMerge.rank(was))) miss("project entries")
                    else if (be == null && digests.entryContent(fe) != digests.entryContent(e)) miss("project entries")
                    else if (be != null && digests.entryContent(fe) != be && digests.entryContent(fe) != digests.entryContent(e)) miss("project entries")
                }
            }
            preserveLocalProjects(incoming, here)
        }
    }

    private fun notes() = with(tally) {
        val notes = input.explicit
        if (notes != null || b.map("notes").length() > 0 || b.map("noteTombstones").length() > 0) {
            section("explicit notes") {
                val here = a.notes ?: error("notes unreadable")
                val now = (here.active.map { it to "a" } + here.trash.map { it to "t" }).associate { (e, w) -> e.id to (w + digests.noteContent(e)) }
                val checked = mutableSetOf<String>()
                if (notes != null) {
                    (notes.active.map { it to "a" } + notes.trash.map { it to "t" }).forEach { (e, w) ->
                        if (org.ecangi.agent.iaaa.SovereignMemory.holdsSecret(e)) { excluded++; return@forEach }   // C4: never imported
                        if (e.id in here.deleted) { if (e.id in now) miss("explicit notes") else excluded++; return@forEach }   // C4-AUD-03: deleted stays absent, never "missing"
                        val before = b.get("notes", e.id)
                        if (before == null) { if (now[e.id] == w + digests.noteContent(e)) restored++ else miss("explicit notes") }
                        else {
                            checked += e.id
                            if (now[e.id] == before) preserved++ else miss("explicit notes")
                        }
                    }
                    notes.deleted.forEach {
                        if (it in here.deleted) excluded++ else if (it in now) preserved++ else {
                            miss("explicit notes")
                            checked += it
                        }
                    }
                }
                preserveLocalNotes(here, now, checked)
            }
        }
    }

    private fun preserveLocalSummaries() = with(tally) {
        val before = b.map("summaries")
        before.keys().asSequence().filterNot(input.summaries::has).forEach { key ->
            val finalRow = a.summaries.optJSONObject(key)
            val now = finalRow?.let { it.optInt("covered").toString() + ":" + digests.hash(it.optString("text")) }
            val prefix = (finalRow?.opt("prefix") as? String)?.let { digests.hash(it) }
            if (now != b.get("summaries", key) || (b.o.has("summaryPrefixes") && prefix != b.get("summaryPrefixes", key)))
                miss("summaries")
        }
    }

    private fun preserveLocalProjects(incoming: List<ProjectStore.Project>, here: Map<String, ProjectStore.Project>) = with(tally) {
        val inbound = incoming.mapTo(HashSet()) { it.id }
        val original = b.map("projects")
        original.keys().asSequence().filterNot { it in inbound }.forEach { id ->
            val final = here[id]
            val fields = b.get("projectFields", id)
            val match = final != null && b.get("projects", id) == digests.projectContent(final) + ":" + final.updated &&
                (fields == null || fields == (digests.projectFields(final) + digests.projectDates(final)).joinToString(","))
            if (!match) miss("projects")
        }
        val incomingEntries = incoming.flatMap { p -> p.entries.map { digests.hash(p.id, it.id) } }.toSet()
        val finalEntries = here.values.flatMap { p -> p.entries.map { digests.hash(p.id, it.id) to it } }.toMap()
        b.map("entries").keys().asSequence().filterNot { it in incomingEntries }.forEach { key ->
            if (finalEntries[key]?.let(digests::entryContent) != b.get("entries", key)) miss("project entries")
        }
        // A project merge may add or deduplicate history, not lose any old history item.
        val history = b.map("projectHistory")
        history.keys().forEach { id ->
            val final = here[id]?.history.orEmpty().map { digests.hash(it.first, it.second) }.toSet()
            val old = JSONArray(history.getString(id))
            if ((0 until old.length()).any { old.getString(it) !in final }) miss("project history")
        }
    }

    private fun preserveLocalNotes(here: SovereignMemory.Snapshot, now: Map<String, String>, checked: Set<String>) = with(tally) {
        b.map("notes").keys().asSequence().filterNot { it in checked }.forEach { id ->
            if (now[id] != b.get("notes", id)) miss("explicit notes")
        }
        // A local deletion decision may never be forgotten by importing an older backup.
        b.map("noteTombstones").keys().forEach { id ->
            if (id !in here.deleted) miss("explicit note tombstones")
        }
    }
}

private class RestoreProjectProof(private val digests: RestoreDigests) {
    fun matches(p: ProjectStore.Project, fin: ProjectStore.Project, before: String?, sides: List<String>?): Boolean =
        when {
            before == null -> digests.projectContent(fin) == digests.projectContent(p)
            sides == null -> ProjectMerge.of(fin, p) == fin
            else -> ProjectMerge.of(fin, p) == fin && fin.updated == maxOf(p.updated, before.substringAfterLast(':').toLong()) &&
                projectFieldsMatch(p, fin, sides) && projectDatesMatch(fin, sides)
        }

    private fun projectFieldsMatch(p: ProjectStore.Project, fin: ProjectStore.Project, sides: List<String>): Boolean =
        digests.projectFields(fin).zip(digests.projectFields(p)).withIndex().all { (n, v) ->
            v.first == v.second || v.first == sides[n] || n == 2 && stateConflictMatches(p, fin, sides[n])
        }

    private fun stateConflictMatches(p: ProjectStore.Project, fin: ProjectStore.Project, before: String): Boolean {
        val alternatives = ProjectStore.stateAlternatives(fin)
        return alternatives.size > 1 && digests.hash(p.state) in alternatives.map { digests.hash(it) } &&
            before in alternatives.map { digests.hash(it) }
    }

    /** A later merge cannot move any decision date backward. */
    private fun projectDatesMatch(fin: ProjectStore.Project, sides: List<String>): Boolean {
        val dates = digests.projectDates(fin)
        return dates[2] >= sides[7].toLong() && dates[1] >= sides[6].toLong() && dates[0] >= sides[5].toLong()
    }
}
