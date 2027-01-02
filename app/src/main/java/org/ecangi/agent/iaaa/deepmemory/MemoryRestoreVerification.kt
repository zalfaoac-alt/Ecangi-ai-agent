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
     * What was here before the restore, as digests (no memory text), plus validated usage counters for exact recovery,
     * sealed with the device key on disk so an interrupted restore is verified against the same baseline when it
     * resumes. Removed when the restore is committed.
     */
    class Baseline(val o: JSONObject) {
        fun map(k: String): JSONObject = o.optJSONObject(k) ?: JSONObject()
        fun has(k: String, id: String) = map(k).has(id)
        fun get(k: String, id: String): String? = map(k).optString(id).takeIf { map(k).has(id) }
        fun encode(): String = o.toString()
        companion object {
            fun capture(a: Actual, capturePromises: Boolean = false, incoming: BackupExtras.Parsed? = null,
                        attemptedNotes: Boolean = false): Baseline {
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
                put("projects", a.projects.asSequence().map {
                    it.id to (digests.projectContent(it) + ":" + it.updated) })
                put("projectFields", a.projects.asSequence().map {
                    it.id to (digests.projectFields(it) + digests.projectDates(it)).joinToString(",") })
                put("projectHistory", a.projects.asSequence().map { p ->
                    p.id to org.json.JSONArray(p.history.map { digests.hash(it.first, it.second) }).toString()
                })
                put("entryStates", a.projects.asSequence().flatMap {
                    p -> p.entries.asSequence().map { digests.hash(p.id, it.id) to it.state.name } })
                put("entries", a.projects.asSequence().flatMap {
                    p -> p.entries.asSequence().map { digests.hash(p.id, it.id) to digests.entryContent(it) } })
                a.notes?.let { n ->
                    put("notes", (n.active.map { it to "a" } + n.trash.map { it to "t" }).asSequence()
                        .map { (e, w) -> e.id to (w + digests.noteContent(e)) })
                    put("noteTombstones", n.deleted.asSequence().map { it to "1" })
                }
                if (attemptedNotes && a.notes == null) o.put("notesReadUnavailable", true)
                a.extras?.let { captureExtras(o, it, digests, incoming, capturePromises) }
                if (capturePromises) checkNotNull(a.extras)
                return Baseline(o)
            }
            private fun captureExtras(o: JSONObject, x: BackupExtras.Stores, digests: RestoreDigests,
                                      incoming: BackupExtras.Parsed?, capturePromises: Boolean) {
                fun put(section: String, pairs: Sequence<Pair<String, Any>>) =
                    o.put(section, JSONObject().apply { pairs.forEach { (k, v) -> put(k, v.toString()) } })
                val gaps = org.json.JSONArray()
                // A backup with no extras must not be unable to recover unrelated facts merely
                // because a local optional ledger is already unreadable. Record the gap explicitly.
                fun capture(section: String, block: () -> Unit) {
                    try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) {
                        if (incoming != null || capturePromises) throw e
                        gaps.put(section)
                    }
                }
                capture("local reminders") {
                    put("localSchedules", x.schedules.transferSnapshot().asSequence().map {
                        it.id to digests.scheduleContent(it)
                    })
                }
                capture("usage days") {
                    RestoreUsageRecovery.capture(digests, o, x.usage)
                }
                capture("sources") {
                    val sources = x.sources.list()
                    put("sources", sources.asSequence().map {
                        digests.hash(it.url, it.contentHash) to digests.hash(
                            it.fetchedAt, it.httpCode, it.contentLength)
                    })
                    put("sourceMetadata", sources.asSequence().map {
                        digests.hash(it.url, it.contentHash) to digests.sourceDetail(it)
                    })
                }
                capture("improvement events") {
                    val events = x.events.strict()
                    put("events", events.asSequence().map { digests.eventKey(it) to "1" })
                    put("eventTimes", events.asSequence().map { digests.eventKey(it) to it.time })
                }
                capture("decisions") {
                    put("decisions", x.decided().entries.asSequence().map { it.toPair() })
                    o.put(LEARNED, x.learnedNow())
                }
                capture("provider settings") {
                    o.put(DynamicProviderBackup.FIELD, DynamicProviderRestore.before(x.providers))
                }
                capture("settings") {
                    put("settings", BackupExtras.SETTINGS.asSequence().mapNotNull { setting ->
                        x.settings.read(setting.store, setting.key)?.let { "${setting.store}/${setting.key}" to it }
                    })
                }
                capture("promises") {
                    o.put("promises", PromiseRestoreEvidence.capture(x.promises.load()))
                    if (capturePromises) o.put(PromiseReminderRestoreVerification.BASELINE,
                        PromiseReminderRestoreVerification.capture(incoming, x.schedules))
                }
                capture("topic cards") { put("topics", topicLines(x.topics.all(), digests).entries.asSequence().map {
                    it.toPair() }) }
                capture("watches") { put("watches", watchLines(x.watches.all(), digests).entries.asSequence().map {
                    it.toPair() }) }
                if (gaps.length() > 0) o.put("localBaselineGaps", gaps)
            }

            fun write(file: File, b: Baseline) {
                val tmp = File(file.path + ".tmp")
                java.io.FileOutputStream(tmp).use { it.write(SecureJson.encode(b.encode())); it.fd.sync() }
                java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            }
            /** null = none (an older checkpoint): verification then falls back to presence only, and says so. */
            fun read(file: File): Baseline? = if (!file.isFile) null else {
                val bytes = file.readBytes()
                check(!DeviceKey.onPhone || MemoryCrypto.isSealed(bytes)) { "The restore baseline is not sealed" }
                Baseline(JSONObject(SecureJson.decode(bytes)))
            }
        }
    }
    fun verify(input: MemoryRestoreInput, a: Actual, b: Baseline?): Result {
        if (b == null) return Result(0, 0, 0, missing(input, a), left(input, a, null))
        return RestoreComparison(input, a, b).compare { left(input, a, b) }
    }

    /** Local readback is attempted even when the backup contains no notes. An unreadable omitted
     * store is reported, not silently counted, and must never block the recovery of other records. */
    suspend fun snapshotForRestore(memory: SovereignMemory, required: Boolean): SovereignMemory.Snapshot? =
        try { memory.snapshotForBackup() } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) {
            if (required) throw e
            null
        }

    private fun left(input: MemoryRestoreInput, a: Actual, baseline: Baseline?): String {
        val before = baseline?.o?.optJSONObject(DynamicProviderBackup.FIELD)
        val rows = input.extras?.providerSettings ?: org.json.JSONArray()
        val found = a.extras?.let { DynamicProviderRestore.verify(it.providers, rows, before) }
        val provider = if (found?.unreadable == true) " Not restored: provider settings. Their storage on this phone " +
            "cannot be opened; it was left as it is. Once it opens again, select the same backup file." else ""
        val unavailable = baseline?.o?.optJSONArray("localBaselineGaps")
        val gaps = (0 until (unavailable?.length() ?: 0)).map { unavailable!!.getString(it) }.toMutableList()
        if (baseline?.o?.optBoolean("notesReadUnavailable") == true) gaps += "explicit notes"
        if (rows.length() == 0 && before?.optBoolean("unreadable") == true) gaps += "provider settings"
        val unreadable = if (gaps.isEmpty()) "" else
            " Local preservation not verified (already unreadable before restore): ${gaps.joinToString(", ")}. Omitted stores were left untouched."
        val unrecorded = baseline?.let { missingLocalProof(it, gaps) }.orEmpty()
        val historical = if (unrecorded.isEmpty()) "" else
            " Local preservation not verified (original checkpoint lacked evidence): ${unrecorded.joinToString(", ")}."
        val usage = if (input.extras?.usageHistoryIncomplete == true ||
            baseline?.o?.optBoolean("usage_history_incomplete") == true)
            " Usage history remains incomplete: unknown days cannot be certified as zero." else ""
        return provider + unreadable + historical + usage
    }
    /** A pending checkpoint is evidence of the past; never recapture or infer its missing sections. */
    private fun missingLocalProof(baseline: Baseline, unavailable: List<String>): List<String> {
        val expected = mapOf(
            "explicit notes" to listOf("notes", "noteTombstones"),
            "local reminders" to listOf("localSchedules"),
            "promises" to listOf("promises"),
            "topic cards" to listOf("topics"),
            "watches" to listOf("watches"),
            "usage days" to listOf("usage"),
            "sources" to listOf("sources", "sourceMetadata"),
            "improvement events" to listOf("events", "eventTimes"),
            "decisions" to listOf("decisions", LEARNED),
            "settings" to listOf("settings"),
            "provider settings" to listOf(DynamicProviderBackup.FIELD)
        )
        return expected.filter { (section, keys) -> section !in unavailable && keys.any { !baseline.o.has(it) } }
            .keys.toList()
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
