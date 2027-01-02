package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.json.JSONObject
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.learning.ExperienceCodec
import java.time.LocalDate

/** The optional portable ledgers are checked independently of notes and conversations. */
internal class RestoreExtrasComparison(
    private val input: MemoryRestoreInput,
    private val a: MemoryRestoreVerification.Actual,
    private val b: MemoryRestoreVerification.Baseline,
    private val digests: RestoreDigests,
    private val tally: RestoreTally
) {
    fun compare() = with(tally) {
        fun named(rows: Collection<*>, section: String) = rows.isNotEmpty() || b.o.has(section)
        val extras = input.extras
        val stores = a.extras
        val sections = listOf("usage", "sources", "events", "decisions", "settings", "localSchedules",
            "promises", "topics", "watches", DynamicProviderBackup.FIELD)
        if (extras == null && sections.none(b.o::has)) return@with
        if (stores == null) {
            missing["local ledgers unreadable"] = 1
            return@with
        }
        val rows = extras ?: BackupExtras.Parsed(emptyMap(), emptyList(), emptyList(), emptyMap(), emptyList())
        if (named(rows.promises, "promises")) section("promises") {
            val check = PromiseRestoreEvidence.verify(rows.promises, stores.promises.load(), b.o.optJSONObject(
                "promises"))
            restored += check.restored; preserved += check.preserved
            if (check.missing > 0) missing["promises"] = check.missing
        }
        if (extras != null) section(PromiseReminderRestoreVerification.SECTION) {
            PromiseReminderRestoreVerification.verify(extras, b.o, stores.schedules, missing)
        }
        if (b.o.has("localSchedules")) localSchedules(stores)
        if (named(rows.topics, "topics")) lines(
            "topic cards", "topics", topicLines(rows.topics, digests)) { topicLines(stores.topics.all(), digests) }
        if (named(rows.watches, "watches"))
            lines("watches", "watches", watchLines(rows.watches, digests)) { watchLines(stores.watches.all(), digests) }
        compareLedgers(rows, stores, extras != null)
    }

    private fun compareLedgers(rows: BackupExtras.Parsed, stores: BackupExtras.Stores, imported: Boolean) {
        fun included(section: String) = imported || b.o.has(section)
        if (included("usage")) usage(rows, stores)
        if (included("sources")) sources(rows, stores)
        if (included("events")) events(rows, stores)
        if (included("decisions")) decisions(rows, stores)
        if (included(DynamicProviderBackup.FIELD)) providers(rows, stores)
        if (included("settings")) settings(rows, stores)
    }

    private fun localSchedules(stores: BackupExtras.Stores?) = with(tally) {
        section("local reminders") {
            val here = checkNotNull(stores).schedules.transferSnapshot().associateBy { it.id }
            b.map("localSchedules").keys().forEach { id ->
                if (here[id]?.let(digests::scheduleContent) != b.get("localSchedules", id)) miss("local reminders")
            }
        }
    }

    private fun usage(extras: BackupExtras.Parsed, stores: BackupExtras.Stores) = with(tally) {
        section("usage days") {
            val incomplete = stores.usage.exportSnapshot().historyIncomplete
            if (incomplete != (extras.usageHistoryIncomplete || b.o.optBoolean("usage_history_incomplete")))
                miss("usage history uncertainty")
            extras.usage.forEach { (day, d) ->
                val now = stores.usage.recordedDay(day)?.let {
                    digests.usageHash(it.calls, it.input, it.cached, it.output, it.partial) }
                val before = b.get("usage", day.toString())
                if (before == null) { if (now == digests.usageHash(d.calls, d.input, d.cached, d.output,
                    d.partial)) restored++ else miss("usage days") }
                else if (now == before) preserved++ else miss("usage days")
            }
            val incoming = extras.usage.keys.mapTo(HashSet()) { it.toString() }
            b.map("usage").keys().asSequence().filterNot { it in incoming }.forEach { day ->
                val now = stores.usage.recordedDay(LocalDate.parse(day))?.let {
                    digests.usageHash(it.calls, it.input, it.cached, it.output, it.partial)
                }
                if (now != b.get("usage", day)) miss("usage days")
            }
        }
    }

    /** Every line of the copy is here now, and every line that was here before is still as it was. */
    private fun lines(name: String, key: String, incoming: Map<String, String>, now: () -> Map<String, String>) = with(
        tally) {
        section(name) {
            val here = now()
            incoming.forEach { (id, content) ->
                val before = b.get(key, id)
                if (here[id] != (before ?: content)) miss(name) else if (before == null) restored++ else preserved++
            }
            b.map(key).keys().asSequence().filterNot { it in incoming }.forEach { id ->
                if (here[id] != b.get(key, id)) miss(name)
            }
        }
    }

    private fun sources(extras: BackupExtras.Parsed, stores: BackupExtras.Stores) = with(tally) {
        section("sources") {
            val here = stores.sources.list().associateBy { digests.hash(it.url, it.contentHash) }
            val incoming = mutableSetOf<String>()
            extras.sources.forEach { e ->
                val k = digests.hash(e.url, e.contentHash)
                incoming += k
                val now = here[k]
                val before = b.get("sources", k)
                if (before == null) {
                    if (now != null && sourceContent(now, digests) == sourceContent(e, digests)) restored++ else
                        miss("sources")
                } else if (preservedSource(now, before, b.get("sourceMetadata", k), digests)) preserved++ else miss("sources")
            }
            b.map("sources").keys().asSequence().filterNot { it in incoming }.forEach { k ->
                if (!preservedSource(here[k], b.get("sources", k), b.get("sourceMetadata", k), digests)) miss("sources")
            }
        }
    }

    private fun events(extras: BackupExtras.Parsed, stores: BackupExtras.Stores) = with(tally) {
        section("improvement events") {
            val here = stores.events.strict()
            val keys = here.mapTo(HashSet()) { digests.eventKey(it) }
            val full = here.size >= FailureLog.MAX_EVENTS
            val oldest = here.minOfOrNull { it.time } ?: Long.MIN_VALUE
            val incoming = mutableSetOf<String>()
            extras.events.map(::cleanEvent).forEach { e ->
                val k = digests.eventKey(e)
                incoming += k
                when {
                    k in keys -> if (b.has("events", k)) preserved++ else restored++
                    full && e.time <= oldest -> excluded++
                    else -> miss("improvement events")
                }
            }
            b.map("events").keys().asSequence().filterNot { it in incoming || it in keys }.forEach { key ->
                val at = b.get("eventTimes", key)?.toLongOrNull()
                // Older checkpoints without a cutoff witness must not silently certify loss.
                if (!full || at == null || at > oldest) miss("improvement events")
            }
        }
    }

    private fun decisions(extras: BackupExtras.Parsed, stores: BackupExtras.Stores) = with(tally) {
        section("decisions") {
            val here = stores.decided()
            val expected = extras.decidedAfter(b.o, stores.learning.load())
            expected.forEach { (k, wanted) ->
                val before = b.get("decisions", k)
                if (here[k] != wanted) miss("decisions") else if (wanted == before) preserved++ else restored++
            }
            val learning = b.o.optJSONObject(LEARNED)?.let(ExperienceCodec::decode)
            val mergedRows = learning?.join(extras.learning)?.let(ExperienceCodec::rows).orEmpty()
            b.map("decisions").keys().asSequence().filterNot(expected::containsKey).forEach { key ->
                if (here[key] != (mergedRows[key] ?: b.get("decisions", key))) miss("decisions")
            }
        }
    }

    private fun providers(extras: BackupExtras.Parsed, stores: BackupExtras.Stores) = with(tally) {
        section("provider settings") {
            val found = DynamicProviderRestore.verify(stores.providers, extras.providerSettings,
                b.o.optJSONObject(DynamicProviderBackup.FIELD))
            restored += found.restored; preserved += found.kept
            if (found.missing > 0) missing["provider settings"] = found.missing
        }
    }

    private fun settings(extras: BackupExtras.Parsed, stores: BackupExtras.Stores) = with(tally) {
        section("settings") {
            extras.settings.forEach { (s, v) ->
                val now = stores.settings.read(s.store, s.key)?.toString()
                val before = b.get("settings", "${s.store}/${s.key}")
                if (before == null) { if (now == v.toString()) restored++ else miss("settings") }
                else if (now == before) preserved++ else miss("settings")
            }
            val incoming = extras.settings.mapTo(HashSet()) { (setting, _) -> "${setting.store}/${setting.key}" }
            b.map("settings").keys().asSequence().filterNot { it in incoming }.forEach { key ->
                val setting = BackupExtras.SETTINGS.firstOrNull { "${it.store}/${it.key}" == key }
                val now = setting?.let { stores.settings.read(it.store, it.key)?.toString() }
                if (now != b.get("settings", key)) miss("settings")
            }
        }
    }

}

internal fun topicLines(cards: List<ThreadLedger.Card>, digests: RestoreDigests): Map<String, String> =
    cards.flatMap { c -> c.lines.map { "${c.id}/${it.id}" to digests.hash(it.kind, it.text, it.done, it.his) } }.toMap()

/** What he asked for; how it stood last belongs to the phone that looks. */
internal fun watchLines(all: List<org.ecangi.agent.iaaa.watch.Watch>, digests: RestoreDigests): Map<String, String> =
    all.associate { it.id to digests.hash(it.subject, it.tellWhen, it.everyMinutes) }

private fun cleanEvent(e: FailureLog.Event) = e.copy(key = e.key.take(80),
        example = e.example.replace(Regex("\\s+"), " ").trim().take(FailureLog.MAX_EXAMPLE))

private fun sourceContent(e: SourceLedger.Entry, digests: RestoreDigests): String = digests.hash(
    e.fetchedAt, e.httpCode, e.contentLength)

private fun preservedSource(row: SourceLedger.Entry?, before: String?, detail: String?,
    digests: RestoreDigests): Boolean {
    if (row == null || sourceContent(row, digests) != before) return false
    return detail == null || digests.sourceDetail(row) == detail
}
