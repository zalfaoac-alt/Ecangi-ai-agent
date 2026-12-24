package org.ecangi.agent.iaaa.deepmemory
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
/** Compare final restore content against the sealed pre-restore baseline. */
internal object MemoryRestoreVerification {
    class Actual(
        val facts: FactStore,
        val summaries: JSONObject,
        val sessions: List<ChatSession>,
        val projects: List<ProjectStore.Project>,
        val notes: SovereignMemory.Snapshot?,
        val extras: BackupExtras.Stores?
    )
    class Result(val restored: Int, val preserved: Int, val excluded: Int, val missing: List<String>)
    private fun h(vararg parts: Any?): String = MessageDigest.getInstance("SHA-256")
        .digest(parts.joinToString("\u0001") { it.toString() }.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    private fun factContent(f: FactStore.Fact) = h(f.text, f.kind, f.updated, f.trashed, f.status)
    private fun governed(f: FactStore.Fact) = h(f.source, f.origin, f.sensitive, f.slot, f.contradicts)   // C4: metadata, not text alone
    private fun versions(f: FactStore.Fact) = f.history.map { h(it.text, it.at) }   // timestamped correction history
    private fun factText(t: String) = h(TextIndex.normalize(t).trim())
    private fun projectContent(p: ProjectStore.Project) = h(p.name, p.objective, p.state, p.stage, p.status, p.updated)
    private fun entryContent(e: ProjectStore.Entry) = h(e.kind, e.text, e.at, e.due, e.state)
    private fun noteContent(e: SovereignMemory.Entry) = h(e.key, e.value, e.timestamp)
    private fun messageKey(sid: String, ts: Long, role: String, content: String) = h(sid, ts, role, content)
    private fun eventKey(e: FailureLog.Event) = h(e.time, e.kind, e.key, e.example)
    private fun cleanEvent(e: FailureLog.Event) = e.copy(key = e.key.take(80),
        example = e.example.replace(Regex("\\s+"), " ").trim().take(FailureLog.MAX_EXAMPLE))
    /**
     * What was here before the restore, as digests only (no memory text), sealed with the device key on disk so an
     * interrupted restore is verified against the same baseline when it resumes. Removed when the restore is committed.
     */
    class Baseline(val o: JSONObject) {
        fun map(k: String): JSONObject = o.optJSONObject(k) ?: JSONObject()
        fun has(k: String, id: String) = map(k).has(id)
        fun get(k: String, id: String): String? = map(k).optString(id).takeIf { map(k).has(id) }
        fun encode(): String = o.toString()
        companion object {
            fun capture(a: Actual, capturePromises: Boolean = false, incoming: BackupExtras.Parsed? = null): Baseline {
                val o = JSONObject()
                fun put(section: String, pairs: Sequence<Pair<String, Any>>) =
                    o.put(section, JSONObject().apply { pairs.forEach { (k, v) -> put(k, v.toString()) } })
                val facts = a.facts.all(includeTrashed = true)
                put("facts", facts.asSequence().map { it.id to (factContent(it) + ":" + it.updated) })
                put("factTexts", facts.asSequence().map { factText(it.text) to "1" })
                put("factMeta", facts.asSequence().map { it.id to (listOf(governed(it)) + versions(it)).joinToString(",") })   // C4
                put("summaries", a.summaries.keys().asSequence().map { k -> val s = a.summaries.getJSONObject(k)
                    k to (s.optInt("covered").toString() + ":" + h(s.optString("text"))) })
                put("sessions", a.sessions.asSequence().map { it.id to h(it.title) })
                put("messages", a.sessions.asSequence().flatMap { s -> s.messages.asSequence().map { messageKey(s.id, it.timestamp, it.role, it.content) to "1" } })
                put("projects", a.projects.asSequence().map { it.id to (projectContent(it) + ":" + it.updated) })
                put("entries", a.projects.asSequence().flatMap { p -> p.entries.asSequence().map { h(p.id, it.id) to entryContent(it) } })
                a.notes?.let { n -> put("notes", (n.active.map { it to "a" } + n.trash.map { it to "t" }).asSequence().map { (e, w) -> e.id to (w + noteContent(e)) }) }
                a.extras?.let { x ->
                    put("usage", x.usage.exportDays().let { d -> d.keys().asSequence().map { k -> val v = d.getJSONObject(k)
                        k to h(v.optLong("calls"), v.optLong("input"), v.optLong("cached"), v.optLong("output")) } })
                    put("sources", x.sources.list().asSequence().map { h(it.url, it.contentHash) to h(it.fetchedAt, it.httpCode, it.contentLength) })
                    put("events", x.events.strict().asSequence().map { eventKey(it) to "1" })
                    put("decisions", x.decisions.strict().entries.asSequence().map { (k, v) -> k to v.name })
                    if ((incoming?.providerSettings?.length() ?: 0) > 0) {
                        o.put(DynamicProviderBackup.FIELD, DynamicProviderBackup.baseline(x.providers))
                    }
                    put("settings", BackupExtras.SETTINGS.asSequence().mapNotNull { setting ->
                        x.settings.read(setting.store, setting.key)?.let { "${setting.store}/${setting.key}" to it }
                    })
                }
                if (capturePromises) {
                    val stores = checkNotNull(a.extras)
                    o.put("promises", PromiseRestoreEvidence.capture(stores.promises.load()))
                    o.put(PromiseReminderRestoreVerification.BASELINE,
                        PromiseReminderRestoreVerification.capture(incoming, stores.schedules))
                }
                return Baseline(o)
            }
            fun write(file: File, b: Baseline) {
                val tmp = File(file.path + ".tmp")
                java.io.FileOutputStream(tmp).use { it.write(SecureJson.encode(b.encode())); it.fd.sync() }
                java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            }
            /** null = none (an older checkpoint): verification then falls back to presence only, and says so. */
            fun read(file: File): Baseline? = if (!file.isFile) null else Baseline(JSONObject(SecureJson.decode(file.readBytes())))
        }
    }
    fun verify(input: MemoryRestoreInput, a: Actual, b: Baseline?): Result {
        if (b == null) return Result(0, 0, 0, missing(input, a))
        var restored = 0; var preserved = 0; var excluded = 0
        val missing = linkedMapOf<String, Int>()
        fun miss(s: String) { missing[s] = (missing[s] ?: 0) + 1 }
        fun section(name: String, block: () -> Unit) = runCatching(block).onFailure { missing["$name unreadable"] = 1 }
        section("facts") {
            val here = a.facts.all(includeTrashed = true).associateBy { it.id }
            for (i in 0 until input.facts.length()) {
                val f = FactStore.decode(input.facts.getJSONObject(i))
                if (SecretFilter.isSecret(f.text)) { excluded++; continue }
                val before = b.get("facts", f.id)
                val final = here[f.id]
                when {
                    before == null && b.has("factTexts", factText(f.text)) ->
                        if (here.values.any { factText(it.text) == factText(f.text) }) preserved++ else miss("facts")
                    before == null || f.updated > before.substringAfterLast(':').toLong() ->
                        if (final != null && final.text == f.text && final.kind == f.kind && final.updated == f.updated && final.status == f.status &&
                            final.trashed == f.trashed && governed(final) == governed(f) && final.history.map { it.text }
                            .containsAll(f.history.filterNot { SecretFilter.isSecret(it.text) }.map { it.text })) restored++ else miss("facts")
                    // C4: a kept record's governance and timestamped history are unchanged too (pre-C4 checkpoints: as before).
                    else -> if (final != null && factContent(final) == before.substringBeforeLast(':') &&
                        (TextIndex.normalize(final.text).trim() == TextIndex.normalize(f.text).trim() || final.history.any { it.text == f.text }) &&
                        b.get("factMeta", f.id)?.split(',')?.let { m -> m[0] == governed(final) && versions(final).containsAll(m.drop(1)) } != false)
                        preserved++ else miss("facts")
                }
            }
        }
        section("summaries") {
            input.summaries.keys().forEach { k ->
                val inc = input.summaries.getJSONObject(k)
                val before = b.get("summaries", k)
                // C4-AUD-08: the policy copy (secrets masked) must be here; a masked copy is an intentional exclusion.
                val policy = BackupSecretValues.text(inc.getString("text"))
                val now = a.summaries.optJSONObject(k)?.let { it.optInt("covered").toString() + ":" + h(it.optString("text")) }
                if (before == null || before.substringBefore(':').toInt() < inc.getInt("covered")) {
                    if (now != inc.getInt("covered").toString() + ":" + h(policy)) miss("summaries")
                    else if (policy != inc.getString("text")) excluded++ else restored++
                } else if (now == before) preserved++ else miss("summaries")
            }
        }
        section("conversations") {
            val here = a.sessions.associateBy { it.id }
            val keys = a.sessions.flatMapTo(HashSet()) { s -> s.messages.map { messageKey(s.id, it.timestamp, it.role, it.content) } }
            input.sessions.forEach { s ->
                val own = here[s.id]
                if (own == null) { miss("conversations"); return@forEach }
                if (!b.has("sessions", s.id) && own.title != s.title) miss("conversations")
                s.messages.forEach { m ->
                    val k = messageKey(s.id, m.timestamp, m.role, m.content)
                    if (k !in keys) miss("conversation messages") else if (b.has("messages", k)) preserved++ else restored++
                }
            }
        }
        section("projects") {
            val here = a.projects.associateBy { it.id }
            for (i in 0 until input.projects.length()) {
                val p = ProjectStore.decode(input.projects.getJSONObject(i))
                val fin = here[p.id] ?: run { miss("projects"); null } ?: continue
                val before = b.get("projects", p.id)
                if (before == null || p.updated > before.substringAfterLast(':').toLong()) {
                    if (projectContent(fin) == projectContent(p)) restored++ else miss("projects")
                } else if (projectContent(fin) == before.substringBeforeLast(':')) preserved++ else miss("projects")
                p.entries.forEach { e ->
                    val fe = fin.entries.firstOrNull { it.id == e.id }
                    val be = b.get("entries", h(p.id, e.id))
                    if (fe == null) miss("project entries")
                    else if (be == null && entryContent(fe) != entryContent(e)) miss("project entries")
                    else if (be != null && entryContent(fe) != be && entryContent(fe) != entryContent(e)) miss("project entries")
                }
            }
        }
        input.explicit?.let { notes ->
            section("explicit notes") {
                val here = a.notes ?: error("notes unreadable")
                val now = (here.active.map { it to "a" } + here.trash.map { it to "t" }).associate { (e, w) -> e.id to (w + noteContent(e)) }
                (notes.active.map { it to "a" } + notes.trash.map { it to "t" }).forEach { (e, w) ->
                    if (org.ecangi.agent.iaaa.SovereignMemory.holdsSecret(e)) { excluded++; return@forEach }   // C4: never imported
                    if (e.id in here.deleted) { if (e.id in now) miss("explicit notes") else excluded++; return@forEach }   // C4-AUD-03: deleted stays absent, never "missing"
                    val before = b.get("notes", e.id)
                    if (before == null) { if (now[e.id] == w + noteContent(e)) restored++ else miss("explicit notes") }
                    else if (now[e.id] == before) preserved++ else miss("explicit notes")
                }
                notes.deleted.forEach { if (it in here.deleted) excluded++ else if (it in now) preserved++ else miss("explicit notes") }
            }
        }
        val extras = input.extras
        val stores = a.extras
        if (!extras?.promises.isNullOrEmpty()) section("promises") {
            val check = PromiseRestoreEvidence.verify(checkNotNull(extras).promises,
                checkNotNull(stores).promises.load(), b.o.optJSONObject("promises"))
            restored += check.restored; preserved += check.preserved
            if (check.missing > 0) missing["promises"] = check.missing
        }
        if (extras != null) section(PromiseReminderRestoreVerification.SECTION) {
            PromiseReminderRestoreVerification.verify(extras, b.o, stores?.schedules, missing)
        }
        if (extras != null && stores != null) {
            section("usage days") {
                extras.usage.forEach { (day, d) ->
                    val now = stores.usage.day(day)?.let { h(it.calls, it.input, it.cached, it.output) }
                    val before = b.get("usage", day.toString())
                    if (before == null) { if (now == h(d.calls, d.input, d.cached, d.output)) restored++ else miss("usage days") }
                    else if (now == before) preserved++ else miss("usage days")
                }
            }
            section("sources") {
                val here = stores.sources.list().associateBy { h(it.url, it.contentHash) }
                extras.sources.forEach { e ->
                    val k = h(e.url, e.contentHash)
                    val now = here[k]?.let { h(it.fetchedAt, it.httpCode, it.contentLength) }
                    val before = b.get("sources", k)
                    if (before == null) { if (now == h(e.fetchedAt, e.httpCode, e.contentLength)) restored++ else miss("sources") }
                    else if (now == before) preserved++ else miss("sources")
                }
            }
            section("improvement events") {
                val here = stores.events.strict()
                val keys = here.mapTo(HashSet()) { eventKey(it) }
                val full = here.size >= FailureLog.MAX_EVENTS
                val oldest = here.minOfOrNull { it.time } ?: Long.MIN_VALUE
                extras.events.map(::cleanEvent).forEach { e ->
                    val k = eventKey(e)
                    when {
                        k in keys -> if (b.has("events", k)) preserved++ else restored++
                        full && e.time <= oldest -> excluded++
                        else -> miss("improvement events")
                    }
                }
            }
            section("decisions") {
                val here = stores.decisions.strict()
                extras.decisions.forEach { (k, v) ->
                    val before = b.get("decisions", k)
                    if (before == null) { if (here[k] == v) restored++ else miss("decisions") }
                    else if (here[k]?.name == before) preserved++ else miss("decisions")
                }
            }
            section("provider settings") { val r = DynamicProviderBackup.verify(stores.providers, extras
                .providerSettings, b.o.optJSONObject(DynamicProviderBackup.FIELD)); restored += r.restored;
                preserved += r.kept; if (r.missing > 0) missing["provider settings"] = r.missing }; section(
                "settings") {
                extras.settings.forEach { (s, v) ->
                    val now = stores.settings.read(s.store, s.key)?.toString()
                    val before = b.get("settings", "${s.store}/${s.key}")
                    if (before == null) { if (now == v.toString()) restored++ else miss("settings") }
                    else if (now == before) preserved++ else miss("settings")
                }
            }
        }
        return Result(restored, preserved, excluded, missing.map { (k, n) -> "$k ($n)" })
    }
    /** Presence-only check, used only when no baseline exists (a checkpoint written by an earlier version). */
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
                (notes.active + notes.trash).count { it.id !in ids && it.id !in here.deleted && !org.ecangi.agent.iaaa.SovereignMemory.holdsSecret(it) }
            }
        }
        if (!input.extras?.promises.isNullOrEmpty()) out += "promises (verification baseline unavailable)"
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
                extras.events.count { e -> here.none { it.time == e.time && it.kind == e.kind } && !(full && e.time < oldest) }
            }
            check("decisions") { val here = stores.decisions.strict(); extras.decisions.keys.count { it !in here } }
            check("provider settings") { DynamicProviderBackup.verify(stores.providers, extras.providerSettings, null)
                .missing }; check("settings") { extras.settings.count { (set, _) -> stores.settings.read(set.store, set
                .key) == null } }
        }
        return out
    }
    /** Sections the backup itself does not carry: told to the owner, never presented as restored. */
    fun notInBackup(input: MemoryRestoreInput): List<String> = buildList {
        if (input.explicit == null) add("explicit notes")
        if (input.extras == null) add("usage, sources, improvement records and settings")
        input.extras?.let {
            if (it.sourcesMissing) add("sources (unreadable when this backup was made)")
            if (it.providersMissing) add("provider settings (unreadable when this backup was made)")
        }
    }
}
