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

    /** C4-AUD-06: a record exists that this answer does not show (a restricted one): said, never named. */
    const val UNDISCLOSED = "records not shown here"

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
        FactStore.Status.CONTRADICTED -> "doubt: differs from confirmed record fact:${f.contradicts}; ask the owner before relying on it"
        FactStore.Status.SUPERSEDED -> "superseded: history, not the current state"
    }

    /**
     * One line of memory with its provenance (C3-AUD-05): the full stable record id, its standing, its source and the
     * record it replaced or doubts, and its date, so a claim can be traced to exactly one record.
     */
    fun line(f: FactStore.Fact, conflict: Boolean = false, possible: Boolean = false, replaced: FactStore.Fact? = null): String {
        val day = java.time.Instant.ofEpochMilli(f.updated).atZone(java.time.ZoneOffset.UTC).toLocalDate()
        val standing = when {
            conflict && possible -> "POSSIBLE CONFLICT: may be about the same subject as another confirmed record; ask the owner"
            conflict -> "CONFLICT: another confirmed record says otherwise; ask the owner which is right"
            else -> label(f)
        }
        val relation = replaced?.let { " · replaces fact:${it.id}" } ?: ""
        return "${f.text} [fact:${f.id} · $standing · source ${f.source} · $day$relation]"
    }

    /**
     * The subject a record is about (C3-AUD-02). An explicit slot is reliable; otherwise the subject is inferred from
     * the
     * owner's words (LocalExtractor's slots) or from a "label: value" note. Inferred subjects only ever raise a
     * POSSIBLE
     * conflict for the owner to settle; they never make one record replace another.
     */
    /** The value a record states for its subject, in the extractor's canonical wording when it can be read that way. */
    private fun value(f: FactStore.Fact): String = LocalExtractor.extract(f.text).firstOrNull { it.slot != null }?.text ?: f.text

    fun subject(f: FactStore.Fact): Pair<String, Boolean>? {
        if (f.slot.isNotBlank()) return f.slot to true
        LocalExtractor.extract(f.text).firstOrNull { it.slot != null }?.slot?.let { return it to false }
        val label = f.text.substringBefore(':', "").trim()
        if (label.isNotEmpty() && label.length <= 40 && f.text.substringAfter(':').isNotBlank()) return "label:" + TextIndex.normalize(label).trim() to false
        return null
    }

    data class Resolution(
        /** The Latest Confirmed State of each subject (slot), plus every other live record. */
        val current: List<FactStore.Fact>,
        /** Records replaced by a newer or more authoritative one (history only). */
        val superseded: List<FactStore.Fact>,
        /** Confirmed records that disagree about the same subject: none is chosen silently. */
        val conflicts: List<List<FactStore.Fact>>,
        /** For a superseded record, the record now standing for its subject. */
        val replacedBy: Map<String, FactStore.Fact>,
        /** Ids of records in a conflict whose shared subject is only inferred (uncertain). */
        val possible: Set<String> = emptySet()
    ) {
        val conflictIds: Set<String> get() = conflicts.flatten().mapTo(HashSet()) { it.id }
        /** Every record that disagrees with [f] (empty when none): shown together, never cut by a ranking limit. */
        fun partners(f: FactStore.Fact): List<FactStore.Fact> = conflicts.firstOrNull { g -> g.any { it.id == f.id } }.orEmpty()
        /** C3-AUD-01: what a matching record stands for now: its replacement when it was superseded, else itself. */
        fun standing(f: FactStore.Fact): FactStore.Fact = replacedBy[f.id] ?: f
        /** Everything a search may match: current records and history (history then resolves through [standing]). */
        val searchable: List<FactStore.Fact> get() = current + superseded
    }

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
                // A doubt or an unverified value waiting beside the confirmed one stays visible as such; a
                // lower-authority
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
        // C3-AUD-02: confirmed records with no shared slot can still be about one subject. They are never merged or
        // superseded on a guess; when they disagree, both are kept and marked as a possible conflict.
        val possible = HashSet<String>()
        // Records already in a confirmed (explicit-slot) conflict take part in the grouping too, so an inferred
        // record of
        // the same subject joins that conflict as a POSSIBLE alternative instead of being left out; the confirmed
        // members keep their confirmed standing.
        current.filter { it.status == FactStore.Status.CONFIRMED }
            .mapNotNull { f -> subject(f)?.let { (s, reliable) -> Triple(s, reliable, f) } }
            .groupBy { it.first }.values.forEach { group ->
                val members = group.map { it.third }
                val existing = conflicts.indexOfFirst { g -> g.any { c -> members.any { it.id == c.id } } }
                if (existing >= 0) {
                    val g = conflicts[existing]
                    // Compared by value, as the owner's words are read: "أنا ساكن ببيروت" and "يسكن في بيروت" agree.
                    val joining = members.filter { m -> g.none { it.id == m.id } }
                        .fold(emptyList<FactStore.Fact>()) { acc, f -> if ((g + acc).any { same(value(it), value(f)) }) acc else acc + f }
                    if (joining.isNotEmpty()) { conflicts[existing] = g + joining; joining.forEach { possible += it.id } }
                    return@forEach
                }
                val distinct = members.fold(emptyList<FactStore.Fact>()) { acc, f -> if (acc.any { same(value(it), value(f)) }) acc else acc + f }
                if (distinct.size > 1) {
                    conflicts += distinct
                    if (group.any { !it.second }) distinct.forEach { possible += it.id }
                }
            }
        return Resolution(current, superseded, conflicts, replacedBy, possible)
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
        Outcome.CONFLICT -> "confirmed records disagree (marked CONFLICT below). Do not choose one yourself; ask the owner which is right." +
            if (UNDISCLOSED in h.unreadable) " Some conflicting records are not shown here; never infer their values." else ""
        Outcome.UNVERIFIED -> "only unconfirmed records match. Present them as unconfirmed (to be checked), never as established fact."
        Outcome.SUPERSEDED -> "only records that were replaced match. They are history, not the current state; say so."
    }
}
