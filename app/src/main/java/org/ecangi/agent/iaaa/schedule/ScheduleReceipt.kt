package org.ecangi.agent.iaaa.schedule

import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Local read-back is not proof that Android will wake the device or deliver a notification. */
internal object ScheduleReceipt {
    private const val SCHEMA = "schedule-local-state-v1"

    fun persisted(tool: String, store: ScheduleStore, written: ScheduleStore.Entry, register: (ScheduleStore.Entry) -> Unit): JSONObject {
        store.confirmAndRegister(written, register)
        return JSONObject().put("receipt", SCHEMA).put("operation", tool).put("id", written.id)
            .put("enabled", written.enabled).put("daily", written.daily).put("time", written.time).put("days", written.days)
            .put("instruction_hash", digest(written.text)).put("delivery_verified", false)
            .put("note", "Local state read back. Android delivery has not been verified.")
    }

    /** Only the native, owner-tapped Promises picker installs this context; no model argument grants it. */
    class PinnedReminder(
        val target: ZonedDateTime,
        private val authorizeCommit: ((() -> JSONObject) -> JSONObject)? = null
    ) : AbstractCoroutineContextElement(Key) {
        internal fun commit(block: () -> JSONObject): JSONObject =
            checkNotNull(authorizeCommit) { "Pinned reminder is missing its owner commit guard" }(block)

        companion object Key : CoroutineContext.Key<PinnedReminder>
    }

    data class ReminderTime(
        val at: LocalDateTime, val deviceMinute: ZonedDateTime, val inMinutes: Long?, val pinnedInstant: Instant? = null
    )
    data class RecordedReminder(val time: String, val zone: String, val pinnedInstant: Instant? = null)

    private fun positiveMinutes(value: Any?): Long? = when (value) {
        is Int -> value.toLong().takeIf { it > 0 }
        is Long -> value.takeIf { it > 0 }
        else -> null
    }

    private fun minuteTime(value: Any?): LocalDateTime? = (value as? String)?.let {
        runCatching { LocalDateTime.parse(it.trim()) }.getOrNull()?.takeIf { t -> t.second == 0 && t.nano == 0 }
    }

    /** Device-clock arithmetic. The existing worker stores local minutes; reject a minute that cannot
     * round-trip to the same instant (a gap or the later occurrence of an overlapping DST minute). */
    fun requestedReminder(args: JSONObject, now: ZonedDateTime, reference: ZonedDateTime = now): ReminderTime? {
        if (args.has("when") == args.has("in_minutes")) return null
        val duration = if (args.has("in_minutes")) positiveMinutes(args.opt("in_minutes")) ?: return null else null
        val minute = (if (duration != null) reference.withZoneSameInstant(now.zone) else now).truncatedTo(ChronoUnit.MINUTES)
        return runCatching {
            val target = if (duration != null) minute.plusMinutes(duration)
                else (minuteTime(args.opt("when")) ?: return null).atZone(now.zone)
            val local = target.toLocalDateTime()
            if (duration == null && local != minuteTime(args.opt("when"))) return null
            if (!target.isAfter(now) || local.atZone(now.zone).toInstant() != target.toInstant()) return null
            target.toInstant().toEpochMilli()
            ReminderTime(local, minute, duration)
        }.getOrNull()
    }

    fun requestedPinned(args: JSONObject, now: ZonedDateTime, pin: PinnedReminder): ReminderTime? {
        val local = minuteTime(args.opt("when")) ?: return null
        val target = pin.target
        val matchesPicker = !args.has("in_minutes") && local == target.toLocalDateTime()
        val representable = local.atZone(target.zone).toInstant() == target.toInstant()
        return if (matchesPicker && representable && target.isAfter(now)) {
            runCatching { ScheduleStore.readPinnedInstant(target.toInstant().toString()) }.getOrNull()?.let {
                ReminderTime(local, now.withZoneSameInstant(target.zone).truncatedTo(ChronoUnit.MINUTES), null, it)
            }
        } else null
    }

    /** Persist and read back the exact computed minute before returning the native receipt. */
    fun recordReminder(store: ScheduleStore, requested: ReminderTime, text: String,
                       register: (ScheduleStore.Entry) -> Unit): JSONObject {
        val entry = store.add(false, requested.at.toString(), text, pinnedInstant = requested.pinnedInstant)
        var registrationFailure: Exception? = null
        val receipt = persisted("remind_at", store, entry) {
            try { register(it) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { registrationFailure = e }
        }.put("device_time", requested.deviceMinute.toString()).apply {
            requested.inMinutes?.let { put("requested_in_minutes", it) }
            entry.pinnedInstant?.let { put("pinned_instant", it.toString()) }
        }
        registrationFailure?.let { failure ->
            val detail = "ALARM_REGISTRATION_FAILED:" + failure.javaClass.simpleName
            store.update(entry.id) { it.copy(lastStatus = "registration_failed", alarmRegistration = "failed",
                alarmRegisteredAt = java.time.Instant.now().toString(), registrationDetail = detail) }
            val reason = "Reminder saved locally for " + entry.time + " but Android alarm registration could not be confirmed (" +
                failure.javaClass.simpleName + "). It may be recovered on reopening; do not create a duplicate."
            receipt.put("status", "error").put("reason", reason).put("registration_detail", detail)
                .put("error", JSONObject().put("code", "ALARM_REGISTRATION_FAILED").put("message", reason))
        }
        return receipt
    }

    /** Bind an unambiguous relative duration in the owner's actual sentence, not an authorization word list.
     * Other formulations still use the native tool schema. Never guess when multiple timings are present. */
    private val explicitArabic = Regex("^\\s*(?:ذكرني|نبهني|فكرني)\\s+بعد\\s+(?:(دقيقتين|دقيقتان|دقيقة(?:\\s+واحدة)?)|([0-9]+)\\s*(?:دقائق|دقيقة))(?=\\s|[،,.!?؟]|$)")
    fun explicitMinutes(ownerText: String): Long? {
        val clean = org.ecangi.agent.iaaa.cite.NumberTokens.normalizeDigits(ownerText)
            .replace(Regex("[\\p{M}ـ]"), "")
        val m = explicitArabic.find(clean) ?: return null
        if (Regex("(?:^|\\s)(?:بعد|كل)(?:\\s|$)").containsMatchIn(clean.substring(m.range.last + 1))) return null
        return when {
            m.groupValues[2].isNotEmpty() -> m.groupValues[2].toLongOrNull()?.takeIf { it > 0 }
            m.groupValues[1].startsWith("دقيقت") -> 2L
            else -> 1L
        }
    }

    private fun deviceMinute(out: JSONObject): ZonedDateTime? =
        (out.opt("device_time") as? String)?.let { value ->
            runCatching { ZonedDateTime.parse(value) }.getOrNull()?.takeIf { it.second == 0 && it.nano == 0 && it.toString() == value }
        }

    /** Local read-back can be reported even when the dispatched arguments are no longer available.
     * This is NOT a verdict that the owner's intended request or Android delivery was verified. */
    fun recordedReminder(out: JSONObject?): RecordedReminder? {
        if (out == null || !hasLocalState("remind_at", out) || out.opt("daily") != false || out.opt("days") != "" ||
            out.has("error") || out.opt("ok") == false) return null
        val at = minuteTime(out.opt("time")) ?: return null
        val base = deviceMinute(out) ?: return null
        val digest = out.opt("instruction_hash") as? String ?: return null
        if (digest.length != 64 || digest.any { it !in "0123456789abcdef" }) return null
        val args = if (out.has("requested_in_minutes")) {
            JSONObject().put("in_minutes", positiveMinutes(out.opt("requested_in_minutes")) ?: return null)
        } else JSONObject().put("when", at.toString())
        val requested = recordedRequest(out, args, at, base) ?: return null
        if (requested.at != at || out.opt("time") != at.toString()) return null
        return RecordedReminder(at.toString(), base.zone.id, requested.pinnedInstant)
    }

    private fun recordedRequest(
        out: JSONObject, args: JSONObject, at: LocalDateTime, base: ZonedDateTime
    ): ReminderTime? {
        if (!out.has("pinned_instant")) return requestedReminder(args, base)
        val target = at.atZone(base.zone)
        return runCatching { ScheduleStore.readPinnedInstant(out.get("pinned_instant")) }.getOrNull()
            ?.takeIf { it == target.toInstant() }
            ?.let { requestedPinned(args, base, PinnedReminder(target)) }
    }

    private val weekdays = listOf("mon monday lun lundi اثنين إثنين تنين", "tue tuesday mar mardi ثلاثاء تلاتا",
        "wed wednesday mer mercredi أربعاء اربعاء اربعا", "thu thursday jeu jeudi خميس",
        "fri friday ven vendredi جمعة", "sat saturday sam samedi سبت", "sun sunday dim dimanche أحد احد")
        .flatMapIndexed { index, day -> day.split(' ').map { it to index + 1 } }.toMap()

    /** Tool field uses explicit weekday codes or whole names. Never discard a partially invalid selector. */
    fun requestedDays(args: JSONObject): String? {
        if (!args.has("days")) return ""
        val text = (args.opt("days") as? String)?.trim() ?: return null
        if (text.isEmpty()) return ""
        val normalized = text.lowercase(java.util.Locale.ROOT)
        when (normalized) {
            "daily", "every day", "كل يوم" -> return ""
            "weekdays", "أيام الأسبوع", "ايام الاسبوع", "jours de semaine", "en semaine" -> return "1,2,3,4,5"
            "weekend", "عطلة الأسبوع", "ويكند", "week-end" -> return "6,7"
        }
        return normalized.split(',', '،').map { part ->
            val key = part.trim().removePrefix("ال")
            weekdays[key] ?: key.toIntOrNull()?.takeIf { it in 1..7 } ?: return null
        }.toSortedSet().joinToString(",")
    }

    fun hasLocalState(tool: String, out: JSONObject?): Boolean =
        out != null && !out.has("error") && out.opt("status") != "error" && out.opt("receipt") == SCHEMA && out.opt("operation") == tool &&
            !(out.opt("id") as? String).isNullOrBlank() && out.opt("delivery_verified") == false &&
            out.opt("enabled") == (tool != "cancel_schedule")

    fun matches(tool: String, out: JSONObject?, args: JSONObject?): Boolean {
        if (out == null || args == null || !hasLocalState(tool, out)) return false
        if (tool == "cancel_schedule") return out.opt("enabled") == false && out.opt("id") == args.opt("id")
        if (out.opt("enabled") != true || out.opt("daily") != (tool == "schedule_daily")) return false
        val time: String
        val text: String
        val days: String
        when (tool) {
            "remind_at" -> {
                if (args.has("when") == args.has("in_minutes")) return false
                if (args.has("in_minutes")) {
                    val minutes = positiveMinutes(args.opt("in_minutes")) ?: return false
                    if (positiveMinutes(out.opt("requested_in_minutes")) != minutes) return false
                    val base = deviceMinute(out) ?: return false
                    time = requestedReminder(args, base)?.at?.toString() ?: return false
                } else {
                    if (out.has("requested_in_minutes")) return false
                    time = minuteTime(args.opt("when"))?.toString() ?: return false
                    if (out.has("device_time") && recordedReminder(out)?.time != time) return false
                }
                text = (args.opt("text") as? String)?.trim() ?: return false
                days = ""
            }
            "schedule_daily" -> {
                val clock = ScheduleStore.timeOfDay(args.opt("time") as? String ?: return false) ?: return false
                if (clock.second != 0 || clock.nano != 0) return false
                time = clock.toString()
                text = (args.opt("instruction") as? String)?.trim() ?: return false
                days = requestedDays(args) ?: return false
            }
            else -> return false
        }
        return text.isNotEmpty() && out.opt("time") == time && out.opt("days") == days && out.opt("instruction_hash") == digest(text)
    }

    private fun digest(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
