package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.json.JSONObject

/**
 * C2 (requirement 7, 8): after every restore stage ran, the stores are read back and every record of the backup must be
 * found, under the same rule its merge applies (nothing already here is replaced; a record known under another id or
 * a summary covering more messages counts as present). A restore is reported as successful only when nothing is
 * missing; otherwise the owner is told exactly which sections are incomplete.
 */
internal object MemoryRestoreVerification {
    class Actual(
        val facts: FactStore,
        val summaries: JSONObject,
        val sessions: List<ChatSession>,
        val projects: List<ProjectStore.Project>,
        val notes: SovereignMemory.Snapshot?,
        val extras: BackupExtras.Stores?
    )

    /** Names of what is missing (empty = everything in the backup is here). Reading a store that fails is "missing". */
    fun missing(input: MemoryRestoreInput, a: Actual): List<String> {
        val out = mutableListOf<String>()
        fun check(section: String, block: () -> Int) {
            val n = runCatching(block).getOrElse { out += "$section (unreadable)"; return }
            if (n > 0) out += "$section ($n)"
        }
        check("facts") {
            (0 until input.facts.length()).count { i ->
                val f = runCatching { FactStore.decode(input.facts.getJSONObject(i)) }.getOrNull() ?: return@count false
                !SecretFilter.isSecret(f.text) && !a.facts.holds(f.id, f.text)
            }
        }
        check("summaries") {
            input.summaries.keys().asSequence().count { k ->
                (a.summaries.optJSONObject(k)?.optInt("covered") ?: -1) < input.summaries.getJSONObject(k).optInt("covered")
            }
        }
        check("conversations") {
            val mine = a.sessions.associateBy { it.id }
            input.sessions.sumOf { s ->
                val own = mine[s.id] ?: return@sumOf 1 + s.messages.size
                val keys = own.messages.mapTo(HashSet()) { Triple(it.timestamp, it.role, it.content) }
                s.messages.count { Triple(it.timestamp, it.role, it.content) !in keys }
            }
        }
        check("projects") {
            val mine = a.projects.associateBy { it.id }
            (0 until input.projects.length()).sumOf { i ->
                val p = runCatching { ProjectStore.decode(input.projects.getJSONObject(i)) }.getOrNull() ?: return@sumOf 0
                val own = mine[p.id] ?: return@sumOf 1
                p.entries.count { e -> own.entries.none { it.id == e.id } }
            }
        }
        input.explicit?.let { notes ->
            check("explicit notes") {
                val here = a.notes ?: error("notes unreadable")
                val ids = (here.active + here.trash).mapTo(HashSet()) { it.id }
                (notes.active + notes.trash).count { it.id !in ids }
            }
        }
        val extras = input.extras
        val stores = a.extras
        if (extras != null && stores != null) {
            check("usage days") { extras.usage.keys.count { stores.usage.day(it) == null } }
            check("sources") {
                val here = stores.sources.list()
                extras.sources.count { e -> here.none { it.url == e.url && it.contentHash == e.contentHash } }
            }
            check("improvement events") {
                val here = stores.events.strict()
                val full = here.size >= FailureLog.MAX_EVENTS
                val oldest = here.minOfOrNull { it.time } ?: Long.MIN_VALUE
                // The log keeps the newest MAX_EVENTS: an older event that fell off a full log was not lost by the restore.
                extras.events.count { e -> here.none { it.time == e.time && it.kind == e.kind } && !(full && e.time < oldest) }
            }
            check("decisions") { val here = stores.decisions.strict(); extras.decisions.keys.count { it !in here } }
            check("settings") { extras.settings.count { (set, _) -> stores.settings.read(set.store, set.key) == null } }
        }
        return out
    }

    /** Sections the backup itself does not carry: told to the owner, never presented as restored. */
    fun notInBackup(input: MemoryRestoreInput): List<String> = buildList {
        if (input.explicit == null) add("explicit notes")
        if (input.extras == null) add("usage, sources, improvement records and settings")
        else if (input.extras.sourcesMissing) add("sources (unreadable when this backup was made)")
    }
}
