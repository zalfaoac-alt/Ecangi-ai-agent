package org.ecangi.agent.iaaa.schedule

import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * The owner's reminders ("ذكّرني غداً الساعة 9…") and daily tasks ("كل صباح الساعة 7 أعطني الطقس وسعر الدولار").
 * Cancelling only switches an entry off: nothing is deleted. The last answer of a daily task is kept with it.
 */
class ScheduleStore(private val file: File) {
    data class Entry(val id: String, val daily: Boolean, val time: String, val text: String,
                     val enabled: Boolean = true, val lastRun: String = "", val lastResult: String = "",
                     /** The reminder came while Eagle's notifications were off: shown in the chat the next time he opens it. */
                     val missed: Boolean = false,
                     /** ISO week days (1 = Monday … 7 = Sunday); empty = every day. */
                     val days: String = "",
                     /** ok · not_shown · skipped_stopped · skipped_module_off · retrying · failed — what really happened at the last run. */
                     val lastStatus: String = "",
                     /** One retry 15 minutes after a failed daily run (no network, model error). */
                     val retryAt: String = "",
                     // Optional diagnostic evidence. Legacy entries have no evidence, never an inferred outcome.
                     val alarmRegistration: String = "",
                     /** UTC time of the latest registration attempt, including failures. */
                     val alarmRegisteredAt: String = "",
                     val registrationDetail: String = "",
                     val alarmReceivedAt: String = "",
                     val deliveryPath: String = "",
                     val notificationStateAtRegistration: String = "",
                     val awaitingActivation: Boolean = false,
                     val pinnedInstant: Instant? = null,
                     /** The rule of a repeating reminder (RFC 5545); empty = once. [time] is its next occasion. */
                     val repeat: String = "",
                     /** The first occasion of the rule: the 31st stays the 31st after a shorter month. */
                     val anchor: String = "",
                     /** "promise:id", "task:id" or "action:id": when that is done, it does not ring. */
                     val about: String = "",
                     /** When he set it (epoch ms); 0 for entries older than this field. */
                     val created: Long = 0,
                     /** The minute a daily task was planned for: a run lost to a phone that was off is known. */
                     val plannedFor: String = "",
                     /** The occasion that rang and can still be postponed; empty once postponed, cancelled or moved. */
                     val offer: String = "",
                     /** Grows each time it is switched off: work begun before that is not its work any more. */
                     val turn: Int = 0,
                     /** Last unacknowledged missed occurrence, separate from the latest delivery. */
                     val missedAt: String = "", val missedResult: String = "", val missedStatus: String = "",
                     val missedCount: Int = 0, val missedText: String = "") {
        init {
            require(pinnedInstant == null || !daily && repeat.isEmpty()) { "Only one-time reminders can pin an instant" }
            require(repeat.isEmpty() || !daily && anchor.isNotEmpty()) {
                "Only reminders repeat, from a first occasion"
            }
        }
        val runnable get() = enabled && !awaitingActivation
        /** Legacy rows become explicit before a later successful delivery can overwrite their evidence. */
        fun preserveMiss(): Entry = if (missed && missedCount == 0) copy(
            missedAt = lastRun, missedResult = lastResult, missedStatus = lastStatus, missedCount = 1, missedText = text) else this
        fun recordMiss(at: String, result: String, status: String): Entry {
            val previous = preserveMiss()
            return previous.copy(missed = true, missedAt = at, missedResult = result, missedStatus = status,
                missedCount = (previous.missedCount.toLong() + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), missedText = text)
        }
        fun missedView(): Entry = preserveMiss().let {
            if (!it.missed) it else it.copy(lastRun = it.missedAt, lastResult = it.missedResult, lastStatus = it.missedStatus,
                text = it.missedText.ifEmpty { it.text })
        }
        fun clearMiss(): Entry = copy(missed = false, missedAt = "", missedResult = "", missedStatus = "", missedCount = 0, missedText = "")
        fun acknowledges(snapshot: Entry): Boolean = preserveMiss().let { current ->
            val seen = snapshot.preserveMiss()
            current.missed && current.missedAt == seen.missedAt && current.missedCount == seen.missedCount &&
                current.missedResult == seen.missedResult && current.missedStatus == seen.missedStatus && current.missedText == seen.missedText
        }
        /** The very occasion a reminder waits for: an alarm meant for another one does not ring it. */
        val occasion: String get() = pinnedInstant?.toString() ?: time
    }

    companion object {
        private val LOCK = Any()
        fun timeOfDay(s: String): LocalTime? = runCatching { LocalTime.parse(s.trim().padStart(TIME_LENGTH, '0')) }.getOrNull()

        /** Next time a daily entry runs, strictly after [now]. */
        fun nextDaily(now: LocalDateTime, time: LocalTime): LocalDateTime =
            now.toLocalDate().atTime(time).let { if (it.isAfter(now)) it else it.plusDays(1) }

        /** Pure: next run on one of [days] (ISO 1..7; empty = every day), strictly after [now]. */
        fun nextOn(now: LocalDateTime, time: LocalTime, days: Set<Int>): LocalDateTime =
            (0..isoWeek.last).map { now.toLocalDate().plusDays(it.toLong()).atTime(time) }
                .first { it.isAfter(now) && (days.isEmpty() || it.dayOfWeek.value in days) }

        fun daySet(days: String): Set<Int> = days.split(',').mapNotNull { it.trim().toIntOrNull()?.takeIf { d -> d in isoWeek } }.toSet()

        private val DAY_NAMES = mapOf("mon" to 1, "tue" to 2, "wed" to 3, "thu" to 4, "fri" to 5, "sat" to 6, "sun" to 7,
            "اثنين" to 1, "إثنين" to 1, "تنين" to 1, "ثلاثاء" to 2, "تلاتا" to 2, "اربعا" to 3, "أربعاء" to 3, "اربعاء" to 3, "خميس" to 4, "جمعة" to 5, "سبت" to 6, "أحد" to 7, "احد" to 7,
            "lun" to 1, "mar" to 2, "mer" to 3, "jeu" to 4, "ven" to 5, "sam" to 6, "dim" to 7)

        /** Pure: "mon,thu" / "الاثنين، الخميس" / "1,4" → "1,4". */
        fun parseDays(text: String): String {
            val normalized = text.lowercase()
            return when {
                weekdaysPattern.containsMatchIn(normalized) -> "1,2,3,4,5"
                weekendPattern.containsMatchIn(normalized) -> "6,7"
                else -> normalized.split(',', '،', ' ', '/').mapNotNull(::parseDay)
                    .toSortedSet().joinToString(",")
            }
        }

        private val weekdaysPattern = Regex("weekdays|أيام الأسبوع|ايام الاسبوع|jours de semaine|en semaine")
        private val weekendPattern = Regex("weekend|عطلة الأسبوع|ويكند|week-end")
        private val isoWeek = 1..7
        private const val TIME_LENGTH = 5

        private fun parseDay(token: String): Int? {
            val day = token.trim().removePrefix("و").removePrefix("ال").removePrefix("يوم")
            return day.toIntOrNull()?.takeIf { it in isoWeek }
                ?: DAY_NAMES.entries.firstOrNull { day.isNotEmpty() && day.startsWith(it.key) }?.value
        }

        fun encode(e: Entry): JSONObject = JSONObject().put("id", e.id).put("daily", e.daily).put("time", e.time).put("text", e.text)
            .put("enabled", e.enabled).put("lastRun", e.lastRun).put("lastResult", e.lastResult).put("missed", e.missed)
            .put("days", e.days).put("lastStatus", e.lastStatus).put("retryAt", e.retryAt)
            .put("alarmRegistration", e.alarmRegistration).put("alarmRegisteredAt", e.alarmRegisteredAt)
            .put("registrationDetail", e.registrationDetail).put("alarmReceivedAt", e.alarmReceivedAt)
            .put("deliveryPath", e.deliveryPath).put("notificationStateAtRegistration", e.notificationStateAtRegistration)
            .put("repeat", e.repeat).put("anchor", e.anchor).put("about", e.about).put("created", e.created)
            .put("plannedFor", e.plannedFor).put("offer", e.offer).put("turn", e.turn)
            .put("missedAt", e.missedAt).put("missedResult", e.missedResult).put("missedStatus", e.missedStatus)
            .put("missedCount", e.missedCount).put("missedText", e.missedText).apply {
                e.pinnedInstant?.let { put("pinnedInstant", it.toString()) }
            }

        /** Historical free-form reminder words follow the same secret policy as the original instruction. */
        internal fun portable(entry: Entry): JSONObject {
            fun safe(text: String) = org.ecangi.agent.iaaa.deepmemory.BackupSecretValues.text(text)
            return encode(entry.copy(text = safe(entry.text), lastResult = safe(entry.lastResult),
                missedText = safe(entry.missedText), missedResult = safe(entry.missedResult)))
        }

        internal fun modelRow(entry: Entry, limit: Int): JSONObject = portable(entry).apply {
            remove("missedText"); remove("missedResult") // these historical words stay on the phone
            put("lastResult", optString("lastResult").take(limit))
        }

        /** Decode an owned portable record, validating supplied fields before using legacy defaults. */
        internal fun decodeTransfer(row: JSONObject): Entry {
            require(row.opt("id") is String && row.opt("daily") is Boolean && row.opt("text") is String && row.opt("time") is String)
            val entry = decode(row)
            require(entry.id.matches(Regex("[a-fA-F0-9]{8}"))) { "Invalid reminder id" }
            val canonical = encode(entry)
            require(canonical.keys().asSequence().all { !row.has(it) || same(row.opt(it), canonical.get(it)) }) {
                "Invalid reminder field type"
            }
            require(if (entry.daily) timeOfDay(entry.time) != null else runCatching { LocalDateTime.parse(entry.time) }.isSuccess) {
                "Invalid reminder time"
            }
            require(entry.repeat.isEmpty() || Recurrence.normal(entry.repeat) == entry.repeat) {
                "Invalid reminder rule"
            }
            require(entry.anchor.isEmpty() || runCatching { LocalDateTime.parse(entry.anchor) }.isSuccess) {
                "Invalid first occasion"
            }
            require(entry.days.isEmpty() || entry.days.split(',').all { it.trim().toIntOrNull() in isoWeek }) {
                "Invalid reminder days"
            }
            return entry.copy(awaitingActivation = false) // portable archives never grant activation
        }

        fun decode(o: JSONObject) = Entry(o.getString("id"), o.optBoolean("daily"), o.optString("time"), o.optString("text"),
            o.optBoolean("enabled", true), o.optString("lastRun"), o.optString("lastResult"), o.optBoolean("missed"),
            o.optString("days"), o.optString("lastStatus"), o.optString("retryAt"),
            o.optString("alarmRegistration"), o.optString("alarmRegisteredAt"), o.optString("registrationDetail"),
            o.optString("alarmReceivedAt"), o.optString("deliveryPath"), o.optString("notificationStateAtRegistration"), o.optBoolean("awaitingActivation"),
            if (o.has("pinnedInstant")) readPinnedInstant(o.get("pinnedInstant")) else null,
            // An unreadable rule must not keep the other reminders from him: this one then rings once.
            o.optString("repeat").takeIf { o.optString("anchor").isNotEmpty() && !o.optBoolean("daily") }.orEmpty(),
            o.optString("anchor"), o.optString("about"), o.optLong("created"), o.optString("plannedFor"),
            o.optString("offer"), o.optInt("turn"), o.optString("missedAt"), o.optString("missedResult"),
            o.optString("missedStatus"), o.optInt("missedCount").coerceAtLeast(0), o.optString("missedText"))

        internal fun readPinnedInstant(raw: Any): Instant {
            require(raw is String) { "Invalid pinned reminder instant" }
            val value = Instant.parse(raw)
            value.toEpochMilli()
            require(value.toString() == raw && value == value.truncatedTo(ChronoUnit.MINUTES)) {
                "Invalid pinned reminder instant"
            }
            return value
        }
    }

    fun all(): List<Entry> = synchronized(LOCK) { read() }
    fun get(id: String): Entry? = synchronized(LOCK) { read().firstOrNull { it.id == id } }

    /** What binds a reminder: the rule it repeats by, what it is about, the instant it must keep in any time zone. */
    data class Tie(val repeat: String = "", val about: String = "", val pinnedInstant: Instant? = null)

    fun add(daily: Boolean, time: String, text: String, days: String = "", tie: Tie = Tie()): Entry =
        synchronized(LOCK) {
            val entries = read()
            Entry(unused(entries), daily, time, text.trim(), days = days, pinnedInstant = tie.pinnedInstant,
                repeat = tie.repeat, anchor = if (tie.repeat.isEmpty()) "" else time, about = tie.about,
                created = System.currentTimeMillis()).also { save(file, entries + it) }
        }

    /** The occasion that rang, once more at [time]: taken and added in one write, so a second press adds nothing. */
    fun again(id: String, occasion: String, time: String, about: String): Entry? = synchronized(LOCK) {
        val entries = read()
        val old = entries.firstOrNull { it.id == id && occasion.isNotEmpty() && it.offer == occasion }
            ?: return@synchronized null
        Entry(unused(entries), false, time, old.text, about = about, created = System.currentTimeMillis())
            .also { later -> save(file, entries.map { if (it.id == id) it.copy(offer = "") else it } + later) }
    }

    fun update(id: String, change: (Entry) -> Entry): Entry? = synchronized(LOCK) {
        val list = read()
        val e = list.firstOrNull { it.id == id } ?: return@synchronized null
        val changed = change(e)
        val n = if (e.enabled && !changed.enabled) changed.copy(turn = e.turn + 1) else changed
        save(file, list.map { if (it.id == id) n else it })
        n
    }

    /** Check the current file itself, not recovery from an earlier version. Keep concurrent edits out while registering. */
    internal fun confirmAndRegister(expected: Entry, register: (Entry) -> Unit) = synchronized(LOCK) {
        val array = JSONArray(SecureJson.decode(file.readBytes()))
        val stored = (0 until array.length()).map { decode(array.getJSONObject(it)) }.singleOrNull { it.id == expected.id }
        check(stored == expected) { "Schedule write could not be read back" }
        register(expected)
    }

    /** Sealed with the phone's key (reminder texts are private); a missing key keeps the file untouched. */
    private fun read(): List<Entry> {
        // A missing key throws Damaged; unlike an absent store, it must never be overwritten.
        val existed = file.exists()
        var out = emptyList<Entry>()
        var opened = false
        SecureJson.read(file) { text ->
            val a = JSONArray(text)
            out = (0 until a.length()).map { decode(a.getJSONObject(it)) }
            opened = true
        }
        // A list that cannot be read falls back to the version saved just before it; only when both are broken is
        // the owner told, once, that the reminders and daily tasks must be set again.
        if (existed && !opened) org.ecangi.agent.iaaa.StorageRecovery.report("Your reminders and daily tasks could not " +
            "be read. The damaged file was kept and a new list was started: please set them again.")
        return out
    }

    /** Use strict reads during transfer. A broken record must not become an empty export or merge target. */
    fun transferSnapshot(): List<Entry> = synchronized(LOCK) {
        val text = SecureJson.text(file) ?: return@synchronized emptyList()
        val rows = JSONArray(text)
        (0 until rows.length()).map { decode(rows.getJSONObject(it)) }.also { list ->
            require(list.distinctBy { it.id }.size == list.size) { "Duplicate reminder identifiers" }
        }
    }

    fun importForOwnerReview(incoming: List<Entry>) = synchronized(LOCK) {
        val local = transferSnapshot().associateBy { it.id }
        val additions = incoming.filter { e ->
            val old = local[e.id]
            require(old == null || old.copy(awaitingActivation = false) == e) { "Conflicting reminder identifier" }
            old == null
        }
        if (additions.isNotEmpty()) save(file, local.values + additions.map { it.copy(awaitingActivation = it.enabled) })
        val stored = transferSnapshot().associateBy { it.id }
        check(incoming.all { stored[it.id]?.copy(awaitingActivation = false) == it }) { "Reminder read-back failed" }
        check(local.all { (id, entry) -> stored[id] == entry }) { "Existing local reminder read-back failed" }
    }

    fun approveTransferred(ids: Set<String>) = synchronized(LOCK) {
        val current = transferSnapshot()
        val updated = current.map { if (it.id in ids) it.copy(awaitingActivation = false) else it }
        if (current != updated) save(file, updated)
    }
}

private fun save(file: File, list: List<ScheduleStore.Entry>) = SecureJson.write(file, JSONArray().apply {
    list.forEach { entry ->
        put(ScheduleStore.encode(entry).apply { if (entry.awaitingActivation) put("awaitingActivation", true) })
    }
}.toString())

private const val ID_LENGTH = 8

private fun unused(entries: List<ScheduleStore.Entry>): String =
    generateSequence { UUID.randomUUID().toString().take(ID_LENGTH) }.first { id -> entries.none { it.id == id } }

/** A small whole number read back from JSON is an Int where a Long was written. */
private fun same(read: Any?, written: Any): Boolean =
    read == written || read is Int && written is Long && read.toLong() == written
