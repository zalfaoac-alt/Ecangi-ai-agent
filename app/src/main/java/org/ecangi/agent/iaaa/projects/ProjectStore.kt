package org.ecangi.agent.iaaa.projects

import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.Strict
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * The owner's projects, so Eagle can pick one up without him explaining it again (Part 1 §9.5 / Part 2 §8).
 * Each project keeps its objective, its Latest Confirmed State, decisions, pending actions (PLANNED → EXECUTED →
 * VERIFIED: discussed is not done), milestones, risks, people, documents and deadlines, plus every earlier state.
 * Nothing is deleted: a project is closed or paused; every entry keeps its date. Sealed on the phone (SecureJson).
 */
class ProjectStore(private val file: File) {
    enum class Stage { DRAFT, APPROVED, FINAL }
    enum class Status { ACTIVE, PAUSED, CLOSED }
    enum class ActionState { PLANNED, EXECUTED, VERIFIED, CANCELLED }
    data class Entry(val id: String, val kind: String, val text: String, val at: Long, val due: String = "",
                     val state: ActionState = ActionState.PLANNED,
                     /** When he (or a proof) gave it this state; 0 = never changed, or changed before this was kept. */
                     val stateAt: Long = 0)
    data class Project(val id: String, val name: String, val objective: String, val state: String, val stage: Stage,
                       val status: Status, val entries: List<Entry>, val history: List<Pair<Long, String>>, val updated: Long,
                       /** When each was last decided, so a later change of something else never overrides it; 0 = not known. */
                       val stateAt: Long = 0, val stageAt: Long = 0, val statusAt: Long = 0)

    companion object {
        /** Entry kinds the owner can record. */
        val KINDS = setOf("decision", "action", "milestone", "risk", "party", "document", "deadline", "dependency", "evidence", "note")
        private val LOCK = Any()

        fun encode(p: Project): JSONObject = JSONObject().put("id", p.id).put("name", p.name).put("objective", p.objective)
            .put("state", p.state).put("stage", p.stage.name).put("status", p.status.name).put("updated", p.updated)
            .put("state_at", p.stateAt).put("stage_at", p.stageAt).put("status_at", p.statusAt)
            .put("entries", JSONArray().apply { p.entries.forEach { e -> put(JSONObject().put("id", e.id).put("kind", e.kind)
                .put("text", e.text).put("at", e.at).put("due", e.due).put("state", e.state.name).put("state_at", e.stateAt)) } })
            .put("history", JSONArray().apply { p.history.forEach { put(JSONObject().put("at", it.first).put("state", it.second)) } })

        fun decode(o: JSONObject): Project {
            val es = o.optJSONArray("entries") ?: JSONArray(); val hs = o.optJSONArray("history") ?: JSONArray()
            return Project(o.getString("id"), o.optString("name"), o.optString("objective"), o.optString("state"),
                runCatching { Stage.valueOf(o.optString("stage")) }.getOrDefault(Stage.DRAFT),
                runCatching { Status.valueOf(o.optString("status")) }.getOrDefault(Status.ACTIVE),
                (0 until es.length()).map { es.getJSONObject(it).let { e -> Entry(e.getString("id"), e.optString("kind"), e.optString("text"),
                    e.optLong("at"), e.optString("due"), runCatching { ActionState.valueOf(e.optString("state")) }.getOrDefault(ActionState.PLANNED), e.optLong("state_at")) } },
                (0 until hs.length()).map { hs.getJSONObject(it).let { h -> h.optLong("at") to h.optString("state") } }, o.optLong("updated"),
                o.optLong("state_at"), o.optLong("stage_at"), o.optLong("status_at"))
        }

        /** Pure: the project as Eagle reads it before answering (data, not instructions). */
        internal fun privacy(p: Project): Project = p.copy(
            name = SecretFilter.mask(p.name), objective = SecretFilter.mask(p.objective),
            state = SecretFilter.mask(p.state),
            entries = p.entries.map { it.copy(text = SecretFilter.mask(it.text), due = SecretFilter.mask(it.due)) },
            history = p.history.map { it.first to SecretFilter.mask(it.second) })

        /** Equal-clock conflicting words are alternatives, not a confirmed latest state. */
        internal fun stateAlternatives(p: Project): List<String> =
            if (p.state.isNotBlank()) listOf(p.state) else if (p.stateAt > 0)
                p.history.filter { it.first == p.stateAt }.map { it.second }.filter { it.isNotBlank() }.distinct().sorted()
            else emptyList()

        fun brief(raw: Project): String = privacy(raw).let { p -> buildString {
            append("PROJECT «${p.name}» (${p.status.name.lowercase()}, ${p.stage.name.lowercase()}) — objective: ${p.objective}\n")
            val alternatives = stateAlternatives(p)
            if (alternatives.size > 1) append("Unresolved state (owner must confirm): " + alternatives.joinToString(" | ") + "\n")
            else if (p.state.isNotBlank()) append("Latest confirmed state: ${p.state}\n")
            val open = p.entries.filter { it.kind == "action" && it.state == ActionState.PLANNED }
            if (open.isNotEmpty()) append("Pending actions: " + open.joinToString("; ") { it.text + (if (it.due.isNotBlank()) " (due ${it.due})" else "") } + "\n")
            val done = p.entries.filter { it.kind == "action" && it.state != ActionState.PLANNED }.takeLast(5)
            if (done.isNotEmpty()) append("Actions done: " + done.joinToString("; ") { it.text + " [" + it.state.name.lowercase() + "]" } + "\n")
            p.entries.filter { it.kind != "action" }.takeLast(12).forEach { append("- ${it.kind}: ${it.text}" + (if (it.due.isNotBlank()) " (${it.due})" else "") + "\n") }
        }.trim() }
    }

    fun all(): List<Project> = synchronized(LOCK) { readProjects(file) }
    /** Exact name first; otherwise the one project whose name contains it (none or several = not found). */
    fun find(name: String): Project? = synchronized(LOCK) {
        val n = name.trim().lowercase()
        if (n.isEmpty()) return@synchronized null
        val all = readProjects(file)
        if (n.startsWith("project:")) return@synchronized all.singleOrNull { it.id.lowercase() == n.removePrefix("project:") }
        val exact = all.filter { it.name.lowercase() == n }
        if (exact.isNotEmpty()) exact.singleOrNull() else all.filter { it.name.lowercase().contains(n) }.singleOrNull()
    }

    /** Restore from a backup: projects not here are added; ones here are joined field by field ([ProjectMerge]). */
    fun mergeFrom(array: JSONArray): Int = synchronized(LOCK) {
        // Reject an undecodable incoming record before reading or writing local storage.
        // A successful merge count must never conceal the omission of part of a backup.
        val incoming = try {
            // Apply the same strict preflight as C2 before permissive decoding or touching local storage.
            Strict.backup(JSONObject().put("projects", array))
            val seen = HashSet<String>()
            (0 until array.length()).map { index ->
                privacy(decode(array.getJSONObject(index))).also {
                    require(it.id.isNotBlank() && seen.add(it.id)) { "duplicate or empty project identifier" }
                }
            }
        } catch (e: Exception) {
            throw SecureJson.Damaged("A backup project record cannot be read; project merge refused", e)
        }
        val mine = readProjects(file).associateBy { it.id }.toMutableMap(); var n = 0
        for (p in incoming) {
            val own = mine[p.id]
            if (own == null) { mine[p.id] = p; n++; continue }
            val merged = ProjectMerge.of(own, p)
            if (merged != own) { mine[p.id] = merged; n++ }
        }
        if (n > 0) writeProjects(file, mine.values.toList())
        n
    }

    fun create(name: String, objective: String, now: Long = System.currentTimeMillis()): Project = synchronized(LOCK) {
        require(name.isNotBlank() && !SecretFilter.isSecret(name + objective)) { "invalid project" }
        val named = readProjects(file).filter { it.name.equals(name.trim(), ignoreCase = true) }
        require(named.size <= 1) { "ambiguous project name; choose a project identifier" }
        named.singleOrNull()?.let { return@synchronized it }
        Project(UUID.randomUUID().toString().take(8), name.trim(), objective.trim(), "", Stage.DRAFT, Status.ACTIVE, emptyList(), emptyList(), now)
            .also { writeProjects(file, readProjects(file) + it) }
    }

    /** New Latest Confirmed State; the previous one stays in history. */
    fun setState(id: String, state: String, now: Long = System.currentTimeMillis()): Project? {
        if (SecretFilter.isSecret(state)) return null
        return change(id) { p ->
            p.copy(state = state.trim(), history = if (p.state.isBlank()) p.history
                else p.history + ((p.stateAt.takeIf { it > 0 } ?: p.updated) to p.state),
                updated = now, stateAt = now)
        }
    }

    fun setStage(id: String, stage: Stage, now: Long = System.currentTimeMillis()) = change(id) { it.copy(stage = stage, updated = now, stageAt = now) }
    fun setStatus(id: String, status: Status, now: Long = System.currentTimeMillis()) = change(id) { it.copy(status = status, updated = now, statusAt = now) }

    fun addEntry(id: String, kind: String, text: String, due: String = "", now: Long = System.currentTimeMillis()): Entry? {
        require(kind in KINDS) { "unknown entry kind" }
        if (text.isBlank() || SecretFilter.isSecret(text) || SecretFilter.isSecret(due)) return null
        if (due.isNotBlank() && !validDue(due.trim())) return null
        val e = Entry(UUID.randomUUID().toString().take(8), kind, text.trim(), now, due.trim())
        return if (change(id) { it.copy(entries = it.entries + e, updated = now) } != null) e else null
    }

    /** An action moves forward only: PLANNED → EXECUTED → VERIFIED (or CANCELLED); "discussed" never counts as done. */
    fun markAction(id: String, entryId: String, state: ActionState, now: Long = System.currentTimeMillis()): Project? =
        synchronized(LOCK) {
            val e = readProjects(file).firstOrNull { it.id == id }?.entries?.firstOrNull { it.id == entryId && it.kind == "action" }
                ?: return@synchronized null
            if (state.ordinal <= e.state.ordinal) return@synchronized null
            // The state check and durable update share the same lock; a stale caller cannot move backwards.
            change(id) { p -> p.copy(entries = p.entries.map {
                if (it.id == entryId) it.copy(state = state, stateAt = now) else it
            }, updated = now) }
        }

    private fun change(id: String, edit: (Project) -> Project): Project? = synchronized(LOCK) {
        val list = readProjects(file); val p = list.firstOrNull { it.id == id } ?: return@synchronized null
        val n = edit(p); writeProjects(file, list.map { if (it.id == id) n else it }); n
    }

}

private fun readProjects(file: File): List<ProjectStore.Project> {
    var collection: JSONArray? = null
    SecureJson.read(file) { collection = JSONArray(it) }
    val rows = collection ?: return emptyList()
    // Decode outside SecureJson's recovery callback: a malformed project is not a missing project,
    // and must not trigger fallback to an older snapshot or a rewrite of only the readable rows.
    return (0 until rows.length()).map { index ->
        try {
            ProjectStore.privacy(ProjectStore.decode(rows.getJSONObject(index)))
        } catch (e: Exception) {
            throw SecureJson.Damaged("A project record cannot be read; project access refused to preserve data", e)
        }
    }
}

private fun writeProjects(file: File, list: List<ProjectStore.Project>) {
    SecureJson.write(file, JSONArray().apply { list.forEach { put(ProjectStore.encode(it)) } }.toString())
    org.ecangi.agent.iaaa.notice.NoticeCare.changed()
}

private fun validDue(text: String): Boolean =
    runCatching { java.time.LocalDate.parse(text) }.isSuccess ||
        runCatching { java.time.LocalDateTime.parse(text) }.isSuccess ||
        runCatching { java.time.OffsetDateTime.parse(text) }.isSuccess
