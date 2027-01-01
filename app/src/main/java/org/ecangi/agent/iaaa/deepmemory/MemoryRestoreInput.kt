package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.json.JSONArray
import org.json.JSONObject

/** Validate all included stores before any restore writes or recovery of a lost device key. */
internal data class MemoryRestoreInput(
    val facts: JSONArray, val summaries: JSONObject, val sessions: List<ChatSession>, val projects: JSONArray,
    val explicit: SovereignMemory.Snapshot? = null,
    val extras: BackupExtras.Parsed? = null
) {
    val empty: Boolean get() = facts.length() == 0 && summaries.length() == 0 && sessions.isEmpty() && projects.length() == 0 &&
        (explicit == null || explicit.active.isEmpty() && explicit.trash.isEmpty() && explicit.deleted.isEmpty()) && (extras == null || extras.empty)

    companion object {
        fun parse(json: String): MemoryRestoreInput {
            val root = JSONObject(json)
            require(root.opt("format") == "eagle-memory") { "not an Eagle memory file" }
            // C2-AUD-03: a section that is present must have exactly the structure and types Eagle writes; only a
            // section
            // that is absent (an older backup) is treated as not carried. Nothing is coerced or guessed.
            Strict.backup(root)
            val version = if (root.has("version")) root.get("version") else 1
            require(version == 1 || version == 2) { "unsupported Eagle backup version" }
            require((version == 2) == root.has(ExplicitMemoryBackup.FIELD)) { "explicit note section does not match the backup version" }
            require(listOf("facts", "summaries", "sessions", "projects", ExplicitMemoryBackup.FIELD, BackupExtras.FIELD).any(root::has)) { "no memory stores in backup" }
            val facts = array(root, "facts")
            ids(facts) { row ->
                if (row.has("history")) require(row.optJSONArray("history") != null) { "invalid fact history" }
                FactStore.decode(row).id
            }
            val summaries = if (!root.has("summaries")) JSONObject() else root.getJSONObject("summaries")
            summaries.keys().forEach { key ->
                val row = summaries.getJSONObject(key)
                require(key.isNotBlank() && (row.opt("covered") as? Number)?.toLong()?.let { it in 0L..Int.MAX_VALUE.toLong() } == true &&
                    row.opt("text") is String) { "invalid session summary" }
            }
            val sessionRows = array(root, "sessions")
            ids(sessionRows) { row ->
                val messages = row.getJSONArray("messages")
                for (i in 0 until messages.length()) {
                    val msg = messages.getJSONObject(i)
                    require(msg.opt("role") in listOf("user", "assistant") && msg.opt("content") is String) { "invalid chat message" }
                }
                row.getString("id")
            }
            val sessions = ChatHistoryManager.deserialize(sessionRows.toString())
            val projects = array(root, "projects")
            ids(projects) { row ->
                listOf("entries", "history").forEach { key ->
                    if (row.has(key)) require(row.optJSONArray(key) != null) { "invalid project data" }
                }
                ProjectStore.decode(row).id
            }
            val explicit = if (version == 2) ExplicitMemoryBackup.decode(root.getJSONObject(ExplicitMemoryBackup.FIELD)) else null
            val extras = if (root.has(BackupExtras.FIELD)) BackupExtras.parse(root.getJSONObject(BackupExtras.FIELD)) else null
            return MemoryRestoreInput(facts, summaries, sessions, projects, explicit, extras)
        }

        private fun array(root: JSONObject, key: String): JSONArray =
            if (root.has(key)) root.getJSONArray(key) else JSONArray()

        private fun ids(rows: JSONArray, decode: (JSONObject) -> String) {
            val seen = HashSet<String>()
            for (i in 0 until rows.length()) {
                val id = decode(rows.getJSONObject(i))
                require(id.isNotBlank() && seen.add(id)) { "duplicate or empty record identifier" }
            }
        }
    }
}

/** C2-AUD-03: the exact shape of every backup section, checked before any store, key or checkpoint is touched. */
internal object Strict {
    private fun fail(what: String): Nothing = throw IllegalArgumentException("malformed backup: $what")

    fun integral(v: Any?, what: String, min: Long = Long.MIN_VALUE): Long {
        val n = when (v) { is Int -> v.toLong(); is Long -> v; else -> fail("$what is not a whole number") }
        if (n < min) fail("$what is out of range")
        return n
    }
    fun text(v: Any?, what: String): String = v as? String ?: fail("$what is not text")
    fun flag(v: Any?, what: String): Boolean = v as? Boolean ?: fail("$what is not true/false")
    fun obj(v: Any?, what: String): JSONObject = v as? JSONObject ?: fail("$what is not an object")
    fun arr(v: Any?, what: String): JSONArray = v as? JSONArray ?: fail("$what is not a list")
    fun objects(a: JSONArray, what: String): List<JSONObject> = (0 until a.length()).map { obj(a.get(it), what) }
    fun <T : Enum<T>> named(v: Any?, values: Array<T>, what: String) { val s = text(v, what); if (values.none { it.name == s }) fail("$what has an unknown value") }

    /** Optional field: absent is fine, present must have the type. */
    private inline fun JSONObject.opt(key: String, check: (Any?) -> Unit) { if (has(key)) check(get(key)) }
    private fun JSONObject.optText(key: String, what: String) = opt(key) { if (it != JSONObject.NULL) text(it, what) }

    fun backup(root: JSONObject) {
        root.opt("version") { integral(it, "version") }
        root.opt("exported") { integral(it, "exported time", 0) }
        root.opt("facts") { objects(arr(it, "facts"), "fact").forEach(::fact) }
        root.opt("summaries") { s -> val o = obj(s, "summaries"); o.keys().forEach { k -> val r = obj(o.get(k), "summary")
            integral(r.opt("covered"), "summary covered count", 0); text(r.opt("text"), "summary text") } }
        root.opt("sessions") { objects(arr(it, "sessions"), "conversation").forEach(::session) }
        root.opt("projects") { objects(arr(it, "projects"), "project").forEach(::project) }
        root.opt(ExplicitMemoryBackup.FIELD) { n -> val o = obj(n, "explicit notes")
            listOf("active", "trash").forEach { k -> objects(arr(o.opt(k), "explicit notes $k"), "explicit note").forEach { r ->
                text(r.opt("id"), "note id"); text(r.opt("key"), "note label"); text(r.opt("value"), "note value"); integral(r.opt("timestamp"), "note time") } } }
        root.opt(BackupExtras.FIELD) { extras(obj(it, "extras")) }
    }

    private fun fact(r: JSONObject) {
        text(r.opt("id"), "fact id"); text(r.opt("text"), "fact text")
        r.opt("kind") { named(it, FactStore.Kind.values(), "fact kind") }
        r.opt("status") { named(it, FactStore.Status.values(), "fact status") }
        r.opt("created") { integral(it, "fact created time") }; r.opt("updated") { integral(it, "fact updated time") }
        r.opt("trashed") { flag(it, "fact trashed") }; r.opt("sensitive") { flag(it, "fact sensitive") }
        listOf("source", "project", "contradicts", "slot", "origin").forEach { r.optText(it, "fact $it") }
        r.opt("history") { objects(arr(it, "fact history"), "fact version").forEach { v -> text(v.opt("text"), "fact version text"); v.opt("at") { a -> integral(a, "fact version time") } } }
    }

    private fun session(r: JSONObject) {
        text(r.opt("id"), "conversation id"); text(r.opt("title"), "conversation title")
        r.optText("project", "conversation project")
        r.opt("updatedAt") { integral(it, "conversation time") }; r.opt("trashed") { flag(it, "conversation trashed") }
        r.opt("trashRevision") { integral(it, "conversation trash revision") }
        messages(r)
        r.opt("branches") { all -> objects(arr(all, "conversation versions"), "conversation version").forEach { b ->
            integral(b.opt("after"), "conversation version place"); messages(b) } }
    }

    private fun messages(r: JSONObject) {
        objects(arr(r.opt("messages"), "conversation messages"), "message").forEach { m ->
            text(m.opt("role"), "message role"); text(m.opt("content"), "message text")
            m.opt("timestamp") { integral(it, "message time") }
            listOf("verification", "rawReply", "unverifiedLabel", "attachment").forEach { m.optText(it, "message $it") }
        }
    }

    private fun project(r: JSONObject) {
        text(r.opt("id"), "project id")
        listOf("name", "objective", "state").forEach { r.optText(it, "project $it") }
        r.opt("stage") { named(it, org.ecangi.agent.iaaa.projects.ProjectStore.Stage.values(), "project stage") }
        r.opt("status") { named(it, org.ecangi.agent.iaaa.projects.ProjectStore.Status.values(), "project status") }
        listOf("updated", "state_at", "stage_at", "status_at").forEach { k -> r.opt(k) { integral(it, "project $k time") } }
        r.opt("entries") { objects(arr(it, "project entries"), "project entry").forEach { e ->
            text(e.opt("id"), "project entry id"); listOf("kind", "text", "due").forEach { k -> e.optText(k, "project entry $k") }
            listOf("at", "state_at").forEach { k -> e.opt(k) { a -> integral(a, "project entry $k time") } }
            e.opt("state") { s -> named(s, org.ecangi.agent.iaaa.projects.ProjectStore.ActionState.values(), "project entry state") } } }
        r.opt("history") { objects(arr(it, "project history"), "project history row").forEach { h ->
            h.opt("at") { a -> integral(a, "project history time") }; h.optText("state", "project history state") } }
    }

    private fun extras(x: JSONObject) {
        integral(x.opt("v"), "extras version")
        x.opt("usage") { u -> val o = obj(u, "usage"); o.keys().forEach { d -> val day = obj(o.get(d), "usage day")
            listOf("calls", "input", "cached", "output").forEach { f -> integral(day.opt(f), "usage $f", 0) }; if (day.has("partial")) require(day.opt("partial") is Boolean) } }
        x.opt("sources") { objects(arr(it, "sources"), "source").forEach { s ->
            listOf("sourceId", "url", "contentHash").forEach { f -> text(s.opt(f), "source $f") }
            integral(s.opt("fetchedAt"), "source time", 0); integral(s.opt("httpCode"), "source status"); integral(s.opt("contentLength"), "source length", 0) } }
        x.opt("events") { objects(arr(it, "events"), "event").forEach { e ->
            integral(e.opt("time"), "event time"); text(e.opt("kind"), "event kind"); text(e.opt("key"), "event key"); e.optText("example", "event example") } }
        x.opt("decisions") { d -> val o = obj(d, "decisions"); o.keys().forEach { k -> text(o.get(k), "decision") } }
        x.opt("settings") { objects(arr(it, "settings"), "setting").forEach { s -> text(s.opt("store"), "setting store"); text(s.opt("key"), "setting key")
            if (!s.has("value")) fail("setting value is missing") } }
        x.opt("sources_unreadable") { flag(it, "sources_unreadable") }; x.opt("provider_settings_unreadable") { flag(it,
            "provider_settings_unreadable") }
    }
}

/** Presence-only check, used only when no baseline exists (a checkpoint written by an earlier version). */
internal fun missingRestoreSections(input: MemoryRestoreInput, a: MemoryRestoreVerification.Actual): List<String> {
    val out = mutableListOf<String>()
    fun check(section: String, block: () -> Int) {
        val n = runCatching(block).getOrElse { out += "$section (unreadable)"; return }
        if (n > 0) out += "$section ($n)"
    }
    check("facts") {
        (0 until input.facts.length()).count { i ->
            val f = runCatching { FactStore.decode(input.facts.getJSONObject(i)) }.getOrNull() ?: return@count false
            !SecretFilter.isSecret(f.text) && !FactStore.isCredentialSlot(f.slot) && !a.facts.holds(f.id, f.text)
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
            val own = mine[s.id] ?: return@sumOf 1 + s.everyMessage.size
            val keys = own.everyMessage.mapTo(HashSet()) { Triple(it.timestamp, it.role, it.content) }
            s.everyMessage.count { Triple(it.timestamp, it.role, it.content) !in keys }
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
            (notes.active + notes.trash).count { it.id !in ids && it.id !in here.deleted && !org.ecangi.agent.iaaa.SovereignMemory.holdsSecret(it) }
        }
    }
    if (!input.extras?.promises.isNullOrEmpty()) out += "promises (verification baseline unavailable)"
    val extras = input.extras
    val stores = a.extras
    if (extras != null && stores != null) {
        check("usage days") { extras.usage.keys.count { stores.usage.recordedDay(it) == null } }
        if (extras.usageHistoryIncomplete) check("usage history uncertainty") {
            if (stores.usage.exportSnapshot().historyIncomplete) 0 else 1
        }
        check("sources") {
            val here = stores.sources.list()
            extras.sources.count { e -> here.none { it.url == e.url && it.contentHash == e.contentHash } }
        }
        check("improvement events") {
            val here = stores.events.strict()
            val full = here.size >= FailureLog.MAX_EVENTS
            val oldest = here.minOfOrNull { it.time } ?: Long.MIN_VALUE
            extras.events.count { e -> here.none { it.time == e.time && it.kind == e.kind } && !(full && e.time < oldest) }
        }
        check("decisions") { val here = stores.decided(); extras.decided().keys.count { it !in here } }
        check("provider settings") { DynamicProviderRestore.verify(stores.providers, extras.providerSettings).missing }
        check("settings") { extras.settings.count { (set, _) -> stores.settings.read(set.store, set
            .key) == null } }
    }
    return out
}
