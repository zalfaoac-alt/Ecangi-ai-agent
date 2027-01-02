package org.ecangi.agent.iaaa.deepmemory


import android.content.Context
import org.ecangi.agent.iaaa.learning.ExperienceCodec
import org.ecangi.agent.iaaa.learning.ExperienceState
import org.ecangi.agent.iaaa.learning.ExperienceInbox
import org.ecangi.agent.iaaa.learning.ExperienceStore
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals
import org.ecangi.agent.iaaa.watch.Watch
import org.ecangi.agent.iaaa.watch.WatchCodec
import org.ecangi.agent.iaaa.watch.WatchStore
import org.ecangi.agent.iaaa.brief.PersonPage
import org.ecangi.agent.iaaa.brief.PersonPages
import org.ecangi.agent.iaaa.foresight.Forecast
import org.ecangi.agent.iaaa.foresight.ForecastCodec
import org.ecangi.agent.iaaa.foresight.ForecastStore
import org.ecangi.agent.iaaa.skills.Skill
import org.ecangi.agent.iaaa.skills.SkillStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/**
 * EAG-014 step 2: the owner's data stores beyond facts, summaries, chats, notes and projects, in the same encrypted
 * backup ("extras" section; v2 only for ledger-wide uncertainty, which older readers must reject). Every section is
 * validated
 * before any restore write. Restore only adds what this phone lacks: nothing already here is replaced, so running it
 * again is harmless. Task, schedule, stop, module-permission, diagnostic and key state stay out (StoreCatalog).
 */
object BackupExtras {
    const val FIELD = "extras"

    enum class Type { BOOLEAN, STRING }
    data class Setting(val store: String, val key: String, val type: Type, val allowed: Set<String>? = null)

    /** Owner choices only. Device or transient state (beep mute, permission prompts, metrics) is not listed. */
    val SETTINGS: List<Setting> = listOf(
        Setting("eagle_approved_avatar_ui", "selected", Type.STRING,
            org.ecangi.agent.cleanv2.components.ApprovedPortrait.entries.map { it.name }.toSet())
    )

    /** Files and preference names this section carries (checked against StoreCatalog by a unit test). */
    val covered: Set<String> = setOf("schedules.json", "usage.json", "source_ledger.json", "improvement_log.json",
        "improvement_decisions.json") +
        SETTINGS.map { it.store } +
        PromiseStore.FILE_NAME + ThreadLedger.FILE_NAME + WatchStore.FILE_NAME + ExperienceStore.FILE_NAME +
        SkillStore.FILE_NAME + ForecastStore.FILE_NAME + PersonPages.FILE_NAME + DynamicProviderBackup.STORE

    interface SettingsAccess {
        fun read(store: String, key: String): Any?
        /** Writes only when [key] is absent; returns true when written. Throws when the write is not committed. */
        fun writeIfAbsent(store: String, key: String, value: Any): Boolean
    }

    class AndroidSettings(private val context: Context) : SettingsAccess {
        private fun prefs(store: String) = context.applicationContext.getSharedPreferences(store, Context.MODE_PRIVATE)
        override fun read(store: String, key: String): Any? = prefs(store).all[key]
        override fun writeIfAbsent(store: String, key: String, value: Any): Boolean {
            val p = prefs(store)
            if (p.contains(key)) return false
            val e = p.edit()
            when (value) { is Boolean -> e.putBoolean(key, value); is String -> e.putString(key, value)
                else -> error("unsupported setting") }
            check(e.commit()) { "setting $store/$key was not saved" }
            return true
        }
    }

    class Stores private constructor(dir: File, val settings: SettingsAccess,
        internal val providers: DynamicProviderRegistry?, internal val legacyProviders: () -> JSONArray = { JSONArray()
        }) {
        val usage = UsageLedger(File(dir, "usage.json"))
        val sources = SourceLedger(dir)
        val events = FailureLog(File(dir, "improvement_log.json"))
        val decisions = ImprovementProposals.Decisions(File(dir, "improvement_decisions.json"))
        val schedules = ScheduleStore(File(dir, "schedules.json"))
        internal val promises = PromiseStore(dir)
        val topics = ThreadLedger(File(dir, ThreadLedger.FILE_NAME))
        val skills = SkillStore(File(dir, SkillStore.FILE_NAME))
        internal val watches = WatchStore(File(dir, WatchStore.FILE_NAME))
        internal val forecasts = ForecastStore(File(dir, ForecastStore.FILE_NAME))
        internal val people = PersonPages(File(dir, PersonPages.FILE_NAME))
        val learning = ExperienceStore(File(dir, ExperienceStore.FILE_NAME))
        private val inbox = ExperienceInbox(File(dir, ExperienceInbox.FILE_NAME))

        /**
         * What a copy must carry (AL-01-R2): the counts with everything that waits already counted, whether or not this
         * phone can save them now. The inbox is read first, so one counted in between is seen as counted. An inbox or
         * counts that cannot be read stop the copy.
         */
        internal fun learned(): ExperienceState = inbox.load().let { learning.load().with(it) }

        companion object {
            fun of(dir: File, settings: SettingsAccess) = Stores(dir, settings, null)
            internal fun of(dir: File, settings: SettingsAccess, providers: DynamicProviderRegistry) = Stores(dir,
                settings, providers)
            fun forApp(context: Context) = Stores(context.filesDir, AndroidSettings(context), DynamicProviderRegistry(
                context)) { DynamicProviderBackup.legacy(context) }
        }
    }

    data class Parsed(
        val usage: Map<LocalDate, UsageLedger.Day>, val sources: List<SourceLedger.Entry>,
            val events: List<FailureLog.Event>,
        val decisions: Map<String, ImprovementProposals.Status>, val settings: List<Pair<Setting, Any>>,
        /** The source ledger could not be read when this backup was made: its section is absent, not empty. */
        val sourcesMissing: Boolean = false, val schedules: List<ScheduleStore.Entry> = emptyList(),
        val promises: List<PromiseRecord> = emptyList(), val learning: ExperienceState = ExperienceState(),
        val providerSettings: JSONArray = JSONArray(), val providersMissing: Boolean = false,
        val usageHistoryIncomplete: Boolean = false, val topics: List<ThreadLedger.Card> = emptyList(),
        val watches: List<Watch> = emptyList(), val skills: List<Skill> = emptyList(),
        val forecasts: List<Forecast> = emptyList(), val people: List<PersonPage> = emptyList()
    ) {
        val empty get() = learning == ExperienceState() && providerSettings.length() == 0 &&
            promises.isEmpty() && topics.isEmpty() && skills.isEmpty() && forecasts.isEmpty() && people.isEmpty() &&
                watches.isEmpty() && schedules.isEmpty() && usage.isEmpty() && !usageHistoryIncomplete &&
                sources.isEmpty() &&
            events.isEmpty() && decisions.isEmpty() && settings.isEmpty()
    }

    data class Counts(val days: Int, val sources: Int, val events: Int, val decisions: Int, val settings: Int)

    fun export(s: Stores): JSONObject {
        // A source address that carries a secret (token, code) is left out rather than altered. A damaged source
        // ledger must not stop every later backup: its section is left out and marked, the rest is still backed up.
        val sourceList = runCatching { s.sources.list() }
        val sources = JSONArray().apply { sourceList.getOrDefault(emptyList()).filter { BackupSecretValues.text(
            it.url) == it.url }.forEach { e ->
            put(JSONObject().put("sourceId", e.sourceId).put("url", e.url).put("fetchedAt", e.fetchedAt)
                .put("httpCode", e.httpCode).put("contentHash", e.contentHash).put(
                    "contentLength", e.contentLength)) } }
        val events = JSONArray().apply { s.events.strict().forEach { e ->
            put(JSONObject().put("time", e.time).put("kind", e.kind.name).put("key", BackupSecretValues.text(e.key))
                .put("example", BackupSecretValues.text(e.example))) } }
        val decisions = JSONObject().apply { s.decisions.strict().forEach { (k, v) -> put(k, v.name) } }
        val settings = JSONArray().apply { SETTINGS.forEach { set ->
            val v = s.settings.read(set.store, set.key)
            if (v != null && valid(set, v)) put(JSONObject().put("store", set.store).put("key", set.key)
                .put("value", v)) } }
        val schedules = JSONArray().apply {
            s.schedules.transferSnapshot().forEach { entry ->
                put(ScheduleStore.portable(entry))
            }
        }
        val providerSettings = runCatching { DynamicProviderBackup.export(s.providers, s.legacyProviders()) }
        val usage = s.usage.exportSnapshot()
        // Older readers must reject rather than silently forget the ledger-wide uncertainty.
        return JSONObject().put("schedules", schedules).put("v", if (usage.historyIncomplete) 2 else 1)
            .put("usage", usage.days).put("sources", sources).put("events", events)
            .put("decisions", decisions).put("settings", settings)
            .put("promises", PromiseStore.encode(s.promises.load()))
            .put("topics", ThreadLedger.encode(s.topics.all()))
            .put("skills", SkillStore.encode(s.skills.all()))
            .put("watches", JSONArray(WatchCodec.encode(s.watches.all())))
            .put("forecasts", ForecastCodec.encode(s.forecasts.all())).put("people", PersonPages.encode(s.people.all()))
            .put("learning", ExperienceCodec.encode(s.learned()))
            .apply {
                if (usage.historyIncomplete) put("usage_history_incomplete", true)
                if (sourceList.isFailure) put("sources_unreadable", true)
                if (providerSettings.isSuccess) put(DynamicProviderBackup.FIELD, providerSettings.getOrThrow())
                else put("provider_settings_unreadable", true)
            }
    }

    private fun valid(set: Setting, v: Any): Boolean = when (set.type) {
        Type.BOOLEAN -> v is Boolean
        Type.STRING -> v is String && (set.allowed == null || v in set.allowed)
    }

    private val HEX = Regex("[0-9a-f]{64}")

    /**
     * Pure validation of the whole section; throws IllegalArgumentException on anything malformed. null = no section.
     */
    fun parse(root: JSONObject?): Parsed? {
        if (root == null) return null
        val version = root.optInt("v", -1)
        require(version == 1 || version == 2) { "unsupported extras section" }
        val usageIncomplete = version == 2
        require(if (usageIncomplete) root.opt("usage_history_incomplete") == true
            else !root.has("usage_history_incomplete")) { "invalid usage history marker" }
        val usage = linkedMapOf<LocalDate, UsageLedger.Day>()
        root.optJSONObject("usage")?.let { u -> u.keys().forEach { k ->
            val day = requireNotNull(runCatching { LocalDate.parse(k) }.getOrNull()) { "invalid usage day" }
            val o = u.getJSONObject(k)
            val n = listOf("calls", "input", "cached", "output").map { f ->
                requireNotNull(when (val raw = o.opt(f)) {
                    is Int -> raw.toLong().takeIf { it >= 0 }
                    is Long -> raw.takeIf { it >= 0 }
                    else -> null
                }) { "invalid usage counts" }
            }
            val partial = if (o.has("partial")) requireNotNull(o.opt("partial") as? Boolean) {
                "invalid partial usage flag" } else false
            usage[day] = UsageLedger.Day(n[0], n[1], n[2], n[3], partial)
        } }
        val ids = HashSet<String>()
        val sources = rows(root, "sources").map { o ->
            val url = o.getString("url"); val hash = o.getString("contentHash"); val code = o.getInt("httpCode")
            val e = SourceLedger.Entry(o.getString("sourceId"), url, o.getLong("fetchedAt"), code, hash,
                o.getInt("contentLength"))
            require(e.sourceId.isNotBlank() && ids.add(e.sourceId)) { "duplicate or empty source identifier" }
            require((url.startsWith("https://") || url.startsWith("http://")) && HEX.matches(hash) &&
                code in 100..599 &&
                e.contentLength >= 0 && e.fetchedAt >= 0) { "invalid source entry" }
            e
        }
        val events = rows(root, "events").map { o ->
            val kind = requireNotNull(runCatching { FailureLog.Kind.valueOf(o.getString("kind")) }.getOrNull()) {
                "invalid event kind"
            }
            FailureLog.Event(o.getLong("time"), kind, o.getString("key"), o.optString("example"))
        }
        val decisions = linkedMapOf<String, ImprovementProposals.Status>()
        root.optJSONObject("decisions")?.let { d -> d.keys().forEach { k ->
            require(k.isNotBlank()) { "empty decision identifier" }
            decisions[k] = requireNotNull(runCatching { ImprovementProposals.Status.valueOf(d.getString(k)) }
                .getOrNull()) {
                "invalid decision status"
            }
        } }
        val settings = rows(root, "settings").mapNotNull { o ->
            // A setting this version does not know is skipped (newer backup); a known setting with a bad value is
            // rejected.
            val set = SETTINGS.firstOrNull { it.store == o.optString("store") && it.key == o.optString("key") } ?:
                return@mapNotNull null
            val v = o.get("value")
            require(valid(set, v)) { "invalid value for setting ${set.store}/${set.key}" }
            set to v
        }
        val schedules = if (root.has("schedules")) root.getJSONArray("schedules") else JSONArray()
        val seen = HashSet<String>()
        val reminders = (0 until schedules.length()).map { index ->
            val entry = ScheduleStore.decodeTransfer(schedules.getJSONObject(index))
            require(seen.add(entry.id)) { "Duplicate reminder id" }
            entry
        }
        val promises = if (root.has("promises")) PromiseStore.decode(root.getJSONArray("promises")) else emptyList()
        val learning = if (!root.has("learning")) ExperienceState()
            else ExperienceCodec.decode(root.getJSONObject("learning"))
        val providers = DynamicProviderBackup.parse(root)
        return Parsed(usage, sources, events, decisions, settings, root.optBoolean("sources_unreadable"),
            reminders, promises, learning, providers, root.optBoolean("provider_settings_unreadable"), usageIncomplete,
            if (root.has("topics")) ThreadLedger.decode(root.getJSONArray("topics")) else emptyList(),
            if (root.has("watches")) watches(root.getJSONArray("watches")) else emptyList(),
            if (root.has("skills")) SkillStore.decode(root.getJSONArray("skills")) else emptyList(),
            if (root.has("forecasts")) ForecastCodec.decode(root.getJSONArray("forecasts")) else emptyList(),
            if (root.has("people")) PersonPages.decode(root.getJSONArray("people")) else emptyList())
    }

    private fun watches(rows: JSONArray): List<Watch> = WatchCodec.decode(rows.toString()).also { all ->
        require(all.map { it.id }.toSet().size == all.size && all.all { it.id.isNotBlank() && it.subject.isNotBlank() &&
            it.everyMinutes >= Watch.SOONEST }) { "invalid watch" }
    }

    private fun rows(root: JSONObject, key: String): List<JSONObject> =
        (root.optJSONArray(key) ?: JSONArray()).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    /**
     * Adds what this phone lacks. Any store failure throws; already-applied parts are not undone but are safe to apply
     * again.
     */
    fun restore(s: Stores, p: Parsed): Counts {
        if (p.schedules.isNotEmpty()) s.schedules.importForOwnerReview(p.schedules)
        s.promises.restore(p.promises)
        if (p.topics.isNotEmpty()) s.topics.mergeFrom(p.topics)
        if (p.skills.isNotEmpty()) s.skills.mergeFrom(p.skills)
        if (p.forecasts.isNotEmpty()) s.forecasts.mergeFrom(p.forecasts)
        if (p.people.isNotEmpty()) s.people.mergeFrom(p.people)
        if (p.watches.isNotEmpty()) s.watches.mergeFrom(p.watches)
        s.learning.mergeFrom(p.learning)
        return Counts(
        days = s.usage.mergeDays(p.usage, p.usageHistoryIncomplete),
        sources = s.sources.mergeFrom(p.sources),
        events = s.events.mergeFrom(p.events),
        decisions = s.decisions.mergeFrom(p.decisions),
        settings = p.settings.count { (set, v) -> s.settings.writeIfAbsent(set.store, set.key, v) } +
            DynamicProviderBackup.restore(s.providers, p.providerSettings)
        )
    }
}
