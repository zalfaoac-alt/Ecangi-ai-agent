package org.ecangi.agent.iaaa.deepmemory

/**
 * C3 (UKMA): the authority rules over the existing stores. Not a store of its own: FactStore stays the single source of
 * truth for facts (with its ids, sources, statuses and history); this decides, for every question, which record is the
 * Latest Confirmed State, which ones are only history, doubts or unverified, which disagree, and how a retrieval turned
 * out, so memory is never silently empty and never presented with more certainty than it has.
 */
object KnowledgeAuthority {
    /** How a retrieval turned out. Every memory block and every recall result carries one. */
    enum class Outcome { FOUND, NOT_FOUND, UNAVAILABLE, PARTIAL, CONFLICT, UNVERIFIED, CORRUPTED, SUPERSEDED, RESTORE_PENDING }

    /** The state of the stores at retrieval time (read before any record is used). */
    data class Health(val restorePending: Boolean = false, val unavailable: Boolean = false, val corrupted: Boolean = false,
                      val unreadable: List<String> = emptyList())

    private val OWNER_SOURCES = setOf("owner", "owner-words", "notes")

    /** Who stands behind a record: the owner's confirmed words first, model inference last. Time only breaks ties. */
    fun authority(f: FactStore.Fact): Int {
        val status = when (f.status) {
            FactStore.Status.CONFIRMED -> 3; FactStore.Status.PROVISIONAL -> 2
            FactStore.Status.CONTRADICTED -> 1; FactStore.Status.SUPERSEDED -> 0
        }
        val source = when { f.source in OWNER_SOURCES -> 2; f.source == "model" -> 0; else -> 1 }
        return status * 10 + source
    }

    fun label(f: FactStore.Fact): String = when (f.status) {
        FactStore.Status.CONFIRMED -> if (f.source in OWNER_SOURCES) "confirmed by the owner" else "confirmed"
        FactStore.Status.PROVISIONAL -> if (f.source == "model") "unverified: model inference" else "unverified"
        FactStore.Status.CONTRADICTED -> "doubt: differs from confirmed record fact:${f.contradicts.take(8)}; ask the owner before relying on it"
        FactStore.Status.SUPERSEDED -> "superseded: history, not the current state"
    }

    /** One line of memory with its provenance: id, standing and date, so a claim can be traced to its record. */
    fun line(f: FactStore.Fact, conflict: Boolean = false): String {
        val day = java.time.Instant.ofEpochMilli(f.updated).atZone(java.time.ZoneOffset.UTC).toLocalDate()
        val standing = if (conflict) "CONFLICT: another confirmed record says otherwise; ask the owner which is right" else label(f)
        return "${f.text} [fact:${f.id.take(8)} · $standing · $day]"
    }

    data class Resolution(
        /** The Latest Confirmed State of each subject (slot), plus every other live record. */
        val current: List<FactStore.Fact>,
        /** Records replaced by a newer or more authoritative one (history only). */
        val superseded: List<FactStore.Fact>,
        /** Confirmed records that disagree about the same subject: none is chosen silently. */
        val conflicts: List<List<FactStore.Fact>>,
        /** For a superseded record, the record now standing for its subject. */
        val replacedBy: Map<String, FactStore.Fact>
    )

    private fun same(a: String, b: String) = TextIndex.normalize(a).trim() == TextIndex.normalize(b).trim()

    fun resolve(all: List<FactStore.Fact>): Resolution {
        val live = all.filter { !it.trashed }
        val superseded = live.filter { it.status == FactStore.Status.SUPERSEDED }.toMutableList()
        val current = mutableListOf<FactStore.Fact>()
        val conflicts = mutableListOf<List<FactStore.Fact>>()
        val replacedBy = HashMap<String, FactStore.Fact>()
        val byId = live.associateBy { it.id }
        live.filter { it.status != FactStore.Status.SUPERSEDED }.groupBy { it.slot.ifBlank { "#" + it.id } }.forEach { (_, group) ->
            val confirmed = group.filter { it.status == FactStore.Status.CONFIRMED }
            val distinct = confirmed.fold(emptyList<FactStore.Fact>()) { acc, f -> if (acc.any { same(it.text, f.text) }) acc else acc + f }
            if (distinct.size > 1) { conflicts += distinct; current += group; return@forEach }
            val top = group.maxWith(compareBy<FactStore.Fact>({ authority(it) }, { it.updated }))
            current += top
            group.filter { it !== top }.forEach { f ->
                // A doubt or an unverified value waiting beside the confirmed one stays visible as such; a lower-authority
                // record that merely repeats an older state is history.
                if (f.status == FactStore.Status.CONTRADICTED || f.status == FactStore.Status.PROVISIONAL && top.status == FactStore.Status.CONFIRMED) current += f
                else { superseded += f; replacedBy[f.id] = top }
            }
        }
        // A superseded record points to what stands for its subject now (slot, or the record it contradicted).
        superseded.forEach { s ->
            if (s.id in replacedBy) return@forEach
            val now = current.firstOrNull { s.slot.isNotBlank() && it.slot == s.slot && it.status == FactStore.Status.CONFIRMED }
                ?: byId[s.contradicts]?.takeIf { it in current }
            if (now != null) replacedBy[s.id] = now
        }
        return Resolution(current, superseded, conflicts, replacedBy)
    }

    /** The outcome of one retrieval, from the stores' health and what was found for the question. */
    fun outcome(h: Health, relevant: List<FactStore.Fact>, conflicting: Boolean, otherFound: Boolean): Outcome = when {
        h.restorePending -> Outcome.RESTORE_PENDING
        h.unavailable -> Outcome.UNAVAILABLE
        h.corrupted -> Outcome.CORRUPTED
        conflicting -> Outcome.CONFLICT
        relevant.isEmpty() && !otherFound -> if (h.unreadable.isNotEmpty()) Outcome.PARTIAL else Outcome.NOT_FOUND
        relevant.isNotEmpty() && relevant.all { it.status == FactStore.Status.SUPERSEDED } && !otherFound -> Outcome.SUPERSEDED
        relevant.isNotEmpty() && relevant.none { it.status == FactStore.Status.CONFIRMED } && !otherFound -> Outcome.UNVERIFIED
        h.unreadable.isNotEmpty() -> Outcome.PARTIAL
        else -> Outcome.FOUND
    }

    /** What the model is told about this retrieval; always present, so memory is never silently empty. */
    fun status(o: Outcome, h: Health): String = "MEMORY STATUS: ${o.name} — " + when (o) {
        Outcome.FOUND -> "use the records below. The current confirmed value of a subject is the one to rely on; doubts and " +
            "unverified records must be presented as such. When the owner asks where something comes from, name its record id."
        Outcome.NOT_FOUND -> "nothing in memory matches this question. Do not invent facts about the owner; if he asks what you " +
            "know, say there is no record of it."
        Outcome.UNAVAILABLE -> "memory could not be read right now. Do not answer as if memory were empty or as if you knew nothing " +
            "about him; say you cannot check his memory at the moment."
        Outcome.CORRUPTED -> "part of memory is damaged and kept aside for the owner's decision. A record missing below may still " +
            "exist; never say it does not. Tell him the memory screen needs his attention when it matters."
        Outcome.RESTORE_PENDING -> "a memory restore is unfinished, so memory is not used until he completes it (selecting the " +
            "same backup again). Say so if the question depends on memory; do not answer as if memory were empty."
        Outcome.PARTIAL -> "some memory could not be read (${h.unreadable.joinToString(", ")}); what is below is incomplete. " +
            "Never treat a missing record as absent."
        Outcome.CONFLICT -> "confirmed records disagree (marked CONFLICT below). Do not choose one yourself; ask the owner which is right."
        Outcome.UNVERIFIED -> "only unconfirmed records match. Present them as unconfirmed (to be checked), never as established fact."
        Outcome.SUPERSEDED -> "only records that were replaced match. They are history, not the current state; say so."
    }
}
