package org.ecangi.agent.iaaa.schedule

import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import java.time.LocalTime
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
                     /** ok · not_shown · skipped_stopped · retrying · failed — what really happened at the last run. */
                     val lastStatus: String = "",
                     /** One retry 15 minutes after a failed daily run (no network, model error). */
                     val retryAt: String = "",
                     /** Empty in legacy records; non-empty only for a positively identified retry. */
                     val retryToken: String = "",
                     /** Date of the latest ordinary slot claimed before execution; never inferred from lastRun. */
                     val lastDailyDate: String = "")

    companion object {
        private val LOCK = Any()
        fun timeOfDay(s: String): LocalTime? = runCatching { LocalTime.parse(s.trim().padStart(5, '0')) }.getOrNull()

        /** Next time a daily entry runs, strictly after [now]. */
        fun nextDaily(now: LocalDateTime, time: LocalTime): LocalDateTime =
            now.toLocalDate().atTime(time).let { if (it.isAfter(now)) it else it.plusDays(1) }

        /** Pure: next run on one of [days] (ISO 1..7; empty = every day), strictly after [now]. */
        fun nextOn(now: LocalDateTime, time: LocalTime, days: Set<Int>): LocalDateTime =
            (0..7).map { now.toLocalDate().plusDays(it.toLong()).atTime(time) }
                .first { it.isAfter(now) && (days.isEmpty() || it.dayOfWeek.value in days) }

        fun daySet(days: String): Set<Int> = days.split(',').mapNotNull { it.trim().toIntOrNull()?.takeIf { d -> d in 1..7 } }.toSet()

        private val DAY_NAMES = mapOf("mon" to 1, "tue" to 2, "wed" to 3, "thu" to 4, "fri" to 5, "sat" to 6, "sun" to 7,
            "اثنين" to 1, "إثنين" to 1, "تنين" to 1, "ثلاثاء" to 2, "تلاتا" to 2, "اربعا" to 3, "أربعاء" to 3, "اربعاء" to 3, "خميس" to 4, "جمعة" to 5, "سبت" to 6, "أحد" to 7, "احد" to 7,
            "lun" to 1, "mar" to 2, "mer" to 3, "jeu" to 4, "ven" to 5, "sam" to 6, "dim" to 7)

        /** Pure: "mon,thu" / "الاثنين، الخميس" / "1,4" → "1,4". */
        fun parseDays(text: String): String {
            val t = text.lowercase()
            if (Regex("weekdays|أيام الأسبوع|ايام الاسبوع|jours de semaine|en semaine").containsMatchIn(t)) return "1,2,3,4,5"
            if (Regex("weekend|عطلة الأسبوع|ويكند|week-end").containsMatchIn(t)) return "6,7"
            return t.split(',', '،', ' ', '/').map { it.trim().removePrefix("و").removePrefix("ال").removePrefix("يوم") }
                .mapNotNull { w -> w.toIntOrNull()?.takeIf { it in 1..7 } ?: DAY_NAMES.entries.firstOrNull { w.isNotEmpty() && w.startsWith(it.key) }?.value }
                .toSortedSet().joinToString(",")
        }

        /**
         * Old rows lack slot identity. An observed run at/after a same-day slot makes
         * automatic replay unsafe, even though it does not prove which slot ran.
         */
        internal fun legacySlotUncertain(e: Entry, slot: LocalDateTime): Boolean {
            if (e.lastDailyDate.isNotEmpty()) return false
            val observed = runCatching { LocalDateTime.parse(e.lastRun) }.getOrNull() ?: return false
            return observed.toLocalDate() == slot.toLocalDate() && !observed.isBefore(slot)
        }

        fun encode(e: Entry): JSONObject = JSONObject().put("id", e.id).put("daily", e.daily).put("time", e.time).put("text", e.text)
            .put("enabled", e.enabled).put("lastRun", e.lastRun).put("lastResult", e.lastResult).put("missed", e.missed)
            .put("days", e.days).put("lastStatus", e.lastStatus).put("retryAt", e.retryAt).put("retryToken", e.retryToken).put("lastDailyDate", e.lastDailyDate)

        fun decode(o: JSONObject) = Entry(o.getString("id"), o.optBoolean("daily"), o.optString("time"), o.optString("text"),
            o.optBoolean("enabled", true), o.optString("lastRun"), o.optString("lastResult"), o.optBoolean("missed"),
            o.optString("days"), o.optString("lastStatus"), o.optString("retryAt"), o.optString("retryToken"), o.optString("lastDailyDate"))
    }

    /** A fallback copy is useful for inspection, but it may predate a cancellation. */
    fun all(requireCurrent: Boolean = false): List<Entry> = synchronized(LOCK) { read(requireCurrent) }
    fun get(id: String, requireCurrent: Boolean = false): Entry? =
        synchronized(LOCK) { read(requireCurrent).firstOrNull { it.id == id } }

    fun add(daily: Boolean, time: String, text: String, days: String = ""): Entry = synchronized(LOCK) {
        val entries = read(requireCurrent = true)
        val id = generateSequence { UUID.randomUUID().toString().take(8) }.first { id -> entries.none { it.id == id } }
        Entry(id, daily, time, text.trim(), days = days).also { write(entries + it) }
    }

    fun update(id: String, change: (Entry) -> Entry): Entry? = synchronized(LOCK) {
        val list = read(requireCurrent = true)
        val e = list.firstOrNull { it.id == id } ?: return@synchronized null
        val n = change(e)
        write(list.map { if (it.id == id) n else it })
        n
    }

    /** Claim the scheduled local slot (not its actual start date) before any ordinary daily effects. */
    internal fun claimDaily(id: String, slot: LocalDateTime, now: LocalDateTime): Entry? = synchronized(LOCK) {
        val entries = read(requireCurrent = true)
        val current = entries.firstOrNull { it.id == id } ?: return@synchronized null
        if (!current.enabled || !current.daily || current.retryToken.isNotEmpty() || slot.isAfter(now))
            return@synchronized null
        val days = daySet(current.days)
        val date = slot.toLocalDate().toString()
        if (slot.toLocalTime() != timeOfDay(current.time) || (days.isNotEmpty() && slot.dayOfWeek.value !in days) ||
            date <= current.lastDailyDate || legacySlotUncertain(current, slot)) return@synchronized null
        val claimed = current.copy(lastDailyDate = date, lastStatus = "daily_outcome_unknown")
        write(entries.map { if (it.id == id) claimed else it })
        claimed
    }

    /** Consume exactly one due retry before any effects. An interrupted claim remains outcome-unknown. */
    internal fun claimRetry(id: String, token: String, now: LocalDateTime): Entry? = synchronized(LOCK) {
        if (token.isBlank()) return@synchronized null
        val entries = read(requireCurrent = true)
        val current = entries.firstOrNull { it.id == id } ?: return@synchronized null
        if (!current.enabled || !current.daily || current.lastStatus != "retrying" || current.retryToken != token)
            return@synchronized null
        val due = runCatching { LocalDateTime.parse(current.retryAt) }.getOrNull() ?: return@synchronized null
        if (due.isAfter(now)) return@synchronized null
        val claimed = current.copy(retryAt = "", retryToken = "", lastStatus = "retry_outcome_unknown")
        write(entries.map { if (it.id == id) claimed else it })
        claimed
    }

    /** Check the current file itself, not recovery from an earlier version. Keep concurrent edits out while registering. */
    internal fun confirmAndRegister(expected: Entry, register: (Entry) -> Unit) = synchronized(LOCK) {
        val array = JSONArray(org.ecangi.agent.iaaa.deepmemory.SecureJson.decode(file.readBytes()))
        val stored = (0 until array.length()).map { decode(array.getJSONObject(it)) }.singleOrNull { it.id == expected.id }
        check(stored == expected) { "Schedule write could not be read back" }
        register(expected)
    }

    /** Sealed with the phone's key (reminder texts are private); a missing key keeps the file untouched. */
    private fun read(requireCurrent: Boolean): List<Entry> {
        if (requireCurrent) {
            if (!file.exists() && !File(file.path + ".prev").exists()) return emptyList()
            return try {
                val array = JSONArray(SecureJson.decode(file.readBytes()))
                (0 until array.length()).map { decode(array.getJSONObject(it)) }
            } catch (e: SecureJson.Damaged) {
                throw e
            } catch (e: Exception) {
                throw SecureJson.Damaged("current schedules cannot be read", e)
            }
        }
        val text = try { org.ecangi.agent.iaaa.deepmemory.SecureJson.text(file) ?: return emptyList() }
            catch (e: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { throw e }   // never treated as "no reminders" and overwritten
        return runCatching { val a = JSONArray(text); (0 until a.length()).map { decode(a.getJSONObject(it)) } }
            .getOrElse { runCatching { file.renameTo(File(file.path + ".damaged-" + System.currentTimeMillis())) }; emptyList() }
    }

    private fun write(list: List<Entry>) = org.ecangi.agent.iaaa.deepmemory.SecureJson.write(file, JSONArray().apply { list.forEach { put(encode(it)) } }.toString())
}
