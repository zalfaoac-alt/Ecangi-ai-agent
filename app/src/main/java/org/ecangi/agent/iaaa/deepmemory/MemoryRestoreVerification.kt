package org.ecangi.agent.iaaa.deepmemory
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.json.JSONObject
import java.io.File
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
    /** [left]: said to him when a part could not be restored here and was left as it is. */
    class Result(
        val restored: Int, val preserved: Int, val excluded: Int, val missing: List<String>, val left: String = ""
    )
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
                val digests = RestoreDigests.current()
                val o = JSONObject().put(RestoreDigests.VERSION_FIELD, RestoreDigests.CURRENT)
                fun put(section: String, pairs: Sequence<Pair<String, Any>>) =
                    o.put(section, JSONObject().apply { pairs.forEach { (k, v) -> put(k, v.toString()) } })
                check(a.facts.healthy()) { "facts unreadable" }
                val facts = a.facts.all(includeTrashed = true)
                check(a.facts.healthy()) { "facts unreadable" }
                FactRestoreProof.capture(o, facts)
                put("summaries", a.summaries.keys().asSequence().map { k -> val s = a.summaries.getJSONObject(k)
                    k to (s.optInt("covered").toString() + ":" + digests.hash(s.optString("text"))) })
                put("summaryPrefixes", a.summaries.keys().asSequence().mapNotNull { k ->
                    (a.summaries.getJSONObject(k).opt("prefix") as? String)?.let { k to digests.hash(it) }
                })
                ConversationRestoreProof.capture(o, a.sessions)
                put("projects", a.projects.asSequence().map { it.id to (digests.projectContent(it) + ":" + it.updated) })
                put("projectFields", a.projects.asSequence().map { it.id to (digests.projectFields(it) + digests.projectDates(it)).joinToString(",") })
                put("projectHistory", a.projects.asSequence().map { p ->
                    p.id to org.json.JSONArray(p.history.map { digests.hash(it.first, it.second) }).toString()
                })
                put("entryStates", a.projects.asSequence().flatMap { p -> p.entries.asSequence().map { digests.hash(p.id, it.id) to it.state.name } })
                put("entries", a.projects.asSequence().flatMap { p -> p.entries.asSequence().map { digests.hash(p.id, it.id) to digests.entryContent(it) } })
                a.notes?.let { n ->
                    put("notes", (n.active.map { it to "a" } + n.trash.map { it to "t" }).asSequence()
                        .map { (e, w) -> e.id to (w + digests.noteContent(e)) })
                    put("noteTombstones", n.deleted.asSequence().map { it to "1" })
                }
                a.extras?.let { captureExtras(o, it, digests, incoming) }
                if (capturePromises) {
                    val stores = checkNotNull(a.extras)
                    o.put("promises", PromiseRestoreEvidence.capture(stores.promises.load()))
                    o.put(PromiseReminderRestoreVerification.BASELINE,
                        PromiseReminderRestoreVerification.capture(incoming, stores.schedules))
                }
                return Baseline(o)
            }
            private fun captureExtras(o: JSONObject, x: BackupExtras.Stores, digests: RestoreDigests,
                                      incoming: BackupExtras.Parsed?) {
                fun put(section: String, pairs: Sequence<Pair<String, Any>>) =
                    o.put(section, JSONObject().apply { pairs.forEach { (k, v) -> put(k, v.toString()) } })
                if (!incoming?.schedules.isNullOrEmpty()) {
                    put("localSchedules", x.schedules.transferSnapshot().asSequence().map {
                        it.id to digests.scheduleContent(it)
                    })
                }
                put("usage", x.usage.exportDays().let { d -> d.keys().asSequence().map { k -> val v = d.getJSONObject(k)
                    k to digests.usageHash(v.optLong("calls"), v.optLong("input"), v.optLong("cached"), v.optLong("output"),
                        v.optBoolean("partial", false)) } })
                val sources = x.sources.list()
                put("sources", sources.asSequence().map {
                    digests.hash(it.url, it.contentHash) to digests.hash(it.fetchedAt, it.httpCode, it.contentLength)
                })
                put("sourceMetadata", sources.asSequence().map {
                    digests.hash(it.url, it.contentHash) to digests.sourceDetail(it)
                })
                val events = x.events.strict()
                put("events", events.asSequence().map { digests.eventKey(it) to "1" })
                put("eventTimes", events.asSequence().map { digests.eventKey(it) to it.time })
                put("decisions", x.decided().entries.asSequence().map { it.toPair() })
                o.put(LEARNED, x.learnedNow())
                if ((incoming?.providerSettings?.length() ?: 0) > 0) {
                    o.put(DynamicProviderBackup.FIELD, DynamicProviderRestore.before(x.providers))
                }
                put("settings", BackupExtras.SETTINGS.asSequence().mapNotNull { setting ->
                    x.settings.read(setting.store, setting.key)?.let { "${setting.store}/${setting.key}" to it }
                })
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
        if (b == null) return Result(0, 0, 0, missing(input, a), left(input, a, null))
        return RestoreComparison(input, a, b).compare { left(input, a, b.o.optJSONObject(DynamicProviderBackup.FIELD)) }
    }

    private fun left(input: MemoryRestoreInput, a: Actual, before: JSONObject?): String {
        val rows = input.extras?.providerSettings ?: return ""
        val found = a.extras?.let { DynamicProviderRestore.verify(it.providers, rows, before) }
        return if (found?.unreadable != true) "" else " Not restored: provider settings. Their storage on this phone " +
            "cannot be opened; it was left as it is. Once it opens again, select the same backup file."
    }
    /** Presence-only check for checkpoints written by an earlier version. */
    fun missing(input: MemoryRestoreInput, a: Actual): List<String> = missingRestoreSections(input, a)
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
