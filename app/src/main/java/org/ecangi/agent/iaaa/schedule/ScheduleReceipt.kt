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
    /** A rule to repeat by, what it is about, or the waiting reminder that only changes its time. */
    data class More(val repeat: String = "", val about: String = "", val move: String? = null)

    data class RecordedReminder(val time: String, val zone: String, val pinnedInstant: Instant? = null)

    /** Device-clock arithmetic. The existing worker stores local minutes; reject a minute that cannot
     * round-trip to the same instant (a gap or the later occurrence of an overlapping DST minute). */
    fun requestedReminder(args: JSONObject, now: ZonedDateTime, reference: ZonedDateTime = now): ReminderTime? {
        if (args.has("when") == args.has("in_minutes")) return null
        val duration = positiveMinutes(args.opt("in_minutes"))
        val absolute = minuteTime(args.opt("when"))
        return when {
            duration != null -> reminderFromTarget(now, reference.withZoneSameInstant(now.zone), duration, null)
            absolute != null -> reminderFromTarget(now, now, null, absolute)
            else -> null
        }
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
    fun recordReminder(store: ScheduleStore, requested: ReminderTime, text: String, more: More = More(),
                       register: (ScheduleStore.Entry) -> Unit): JSONObject {
        val entry = if (more.move == null) store.add(false, requested.at.toString(), text,
            tie = ScheduleStore.Tie(more.repeat, more.about, requested.pinnedInstant))
            else checkNotNull(store.update(more.move) { ReminderRequest.moved(it, requested.at, text) }) {
                "Unknown reminder"
            }
        var registrationFailure: Exception? = null
        val receipt = persisted("remind_at", store, entry) {
            try { register(it) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { registrationFailure = e }
        }.put("device_time", requested.deviceMinute.toString()).apply {
            requested.inMinutes?.let { put("requested_in_minutes", it) }
            entry.pinnedInstant?.let { put("pinned_instant", it.toString()) }
            if (entry.repeat.isNotEmpty()) put("repeat", entry.repeat)
            if (entry.about.isNotEmpty()) put("about", entry.about)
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
        val furtherTiming = Regex("(?:^|\\s)(?:بعد|كل)(?:\\s|$)")
        return when {
            furtherTiming.containsMatchIn(clean.substring(m.range.last + 1)) -> null
            m.groupValues[2].isNotEmpty() -> m.groupValues[2].toLongOrNull()?.takeIf { it > 0 }
            m.groupValues[1].startsWith("دقيقت") -> 2L
            else -> 1L
        }
    }

    /** Local read-back can be reported even when the dispatched arguments are no longer available.
     * This is NOT a verdict that the owner's intended request or Android delivery was verified. */
    fun recordedReminder(out: JSONObject?): RecordedReminder? =
        out?.takeIf { hasLocalState("remind_at", it) && isReminderReceipt(it) }?.let { receipt ->
            val at = minuteTime(receipt.opt("time")) ?: return@let null
            val base = deviceMinute(receipt) ?: return@let null
            val request = if (receipt.has("requested_in_minutes")) {
                val duration = positiveMinutes(receipt.opt("requested_in_minutes")) ?: return@let null
                JSONObject().put("in_minutes", duration)
            } else JSONObject().put("when", at.toString())
            val requested = recordedRequest(receipt, request, at, base)
            if (requested?.at == at && receipt.opt("time") == at.toString()) {
                RecordedReminder(at.toString(), base.zone.id, requested.pinnedInstant)
            } else null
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

    /** Tool field uses explicit weekday codes or whole names. Never discard a partially invalid selector. */
    fun requestedDays(args: JSONObject): String? {
        val text = if (args.has("days")) args.opt("days") as? String else ""
        return text?.trim()?.lowercase(java.util.Locale.ROOT)?.let(::normalizeDays)
    }

    fun hasLocalState(tool: String, out: JSONObject?): Boolean =
        out != null && !out.has("error") && out.opt("status") != "error" && out.opt("receipt") == SCHEMA && out.opt("operation") == tool &&
            !(out.opt("id") as? String).isNullOrBlank() && out.opt("delivery_verified") == false &&
            out.opt("enabled") == (tool != "cancel_schedule")

    fun matches(tool: String, out: JSONObject?, args: JSONObject?): Boolean {
        if (out == null || args == null || !hasLocalState(tool, out)) return false
        val enabled = out.opt("enabled")
        return when {
            tool == "cancel_schedule" -> enabled == false && out.opt("id") == args.opt("id")
            enabled != true || out.opt("daily") != (tool == "schedule_daily") -> false
            tool == "remind_at" -> matchReminder(out, args)
            tool == "schedule_daily" -> matchDaily(out, args)
            else -> false
        }
    }
}

private fun positiveMinutes(value: Any?): Long? = when (value) {
    is Int -> value.toLong().takeIf { it > 0 }
    is Long -> value.takeIf { it > 0 }
    else -> null
}

private fun minuteTime(value: Any?): LocalDateTime? = (value as? String)?.let {
    runCatching { LocalDateTime.parse(it.trim()) }.getOrNull()?.takeIf { t -> t.second == 0 && t.nano == 0 }
}

private fun deviceMinute(out: JSONObject): ZonedDateTime? =
    (out.opt("device_time") as? String)?.let { value ->
        runCatching { ZonedDateTime.parse(value) }.getOrNull()?.takeIf { it.second == 0 && it.nano == 0 && it.toString() == value }
    }

private val weekdays = listOf("mon monday lun lundi اثنين إثنين تنين", "tue tuesday mar mardi ثلاثاء تلاتا",
    "wed wednesday mer mercredi أربعاء اربعاء اربعا", "thu thursday jeu jeudi خميس",
    "fri friday ven vendredi جمعة", "sat saturday sam samedi سبت", "sun sunday dim dimanche أحد احد")
    .flatMapIndexed { index, day -> day.split(' ').map { it to index + 1 } }.toMap()

private fun digest(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
private val instructionHash = Regex("[0-9a-f]{64}")
private val isoWeek = 1..7

private fun isReminderReceipt(out: JSONObject): Boolean {
    val hash = out.opt("instruction_hash") as? String
    return out.opt("daily") == false && out.opt("days") == "" && out.opt("ok") != false &&
        hash?.let(instructionHash::matches) == true
}

private fun reminderFromTarget(
    now: ZonedDateTime, reference: ZonedDateTime, duration: Long?, absolute: LocalDateTime?
): ScheduleReceipt.ReminderTime? = runCatching {
    val minute = reference.truncatedTo(ChronoUnit.MINUTES)
    val target = if (duration != null) minute.plusMinutes(duration) else checkNotNull(absolute).atZone(now.zone)
    val local = target.toLocalDateTime()
    val valid = (absolute == null || local == absolute) && target.isAfter(now) &&
        local.atZone(now.zone).toInstant() == target.toInstant()
    if (valid) {
        target.toInstant().toEpochMilli()
        ScheduleReceipt.ReminderTime(local, minute, duration)
    } else null
}.getOrNull()

private fun normalizeDays(normalized: String): String? {
    return when (normalized) {
        "", "daily", "every day", "كل يوم" -> ""
        "weekdays", "أيام الأسبوع", "ايام الاسبوع", "jours de semaine", "en semaine" -> "1,2,3,4,5"
        "weekend", "عطلة الأسبوع", "ويكند", "week-end" -> "6,7"
        else -> normalized.split(',', '،').map { part ->
            val key = part.trim().removePrefix("ال")
            weekdays[key] ?: key.toIntOrNull()?.takeIf { it in isoWeek } ?: return null
        }.toSortedSet().joinToString(",")
    }
}

private fun matchReminder(out: JSONObject, args: JSONObject): Boolean {
    val relative = args.has("in_minutes")
    if (args.has("when") == relative) return false
    val time = if (relative) relativeReceiptTime(out, args) else {
        minuteTime(args.opt("when"))?.toString()?.takeIf {
            !out.has("requested_in_minutes") && (!out.has("device_time") || ScheduleReceipt.recordedReminder(out)?.time == it)
        }
    }
    val rule = (args.opt("repeat") as? String).orEmpty()
    val sameRule = rule.isBlank() || out.opt("repeat") == Recurrence.normal(rule)
    val sameSubject = !args.has("about") || out.optString("about") == args.opt("about")
    return if (args.has("id")) matchMoved(out, args, time)
        else sameRule && sameSubject && matchDetails(out, time, "", args.opt("text"))
}

/** A reminder that was moved: the same record at the time he asked for; its words count only if he changed them. */
private fun matchMoved(out: JSONObject, args: JSONObject, time: String?): Boolean {
    val words = (args.opt("text") as? String).orEmpty()
    return out.opt("id") == args.opt("id") && time != null && out.opt("time") == time &&
        (words.isBlank() || matchDetails(out, time, "", words))
}

private fun relativeReceiptTime(out: JSONObject, args: JSONObject): String? {
    val duration = positiveMinutes(args.opt("in_minutes"))
    val base = deviceMinute(out)
    val actual = positiveMinutes(out.opt("requested_in_minutes"))
    return if (duration != null && duration == actual && base != null) {
        ScheduleReceipt.requestedReminder(args, base)?.at?.toString()
    } else null
}

private fun matchDaily(out: JSONObject, args: JSONObject): Boolean {
    val clock = (args.opt("time") as? String)?.let(ScheduleStore::timeOfDay)
        ?.takeIf { it.second == 0 && it.nano == 0 }
    return matchDetails(out, clock?.toString(), ScheduleReceipt.requestedDays(args), args.opt("instruction"))
}

private fun matchDetails(out: JSONObject, time: String?, days: String?, value: Any?): Boolean {
    val text = (value as? String)?.trim().orEmpty()
    return time != null && days != null && text.isNotEmpty() && out.opt("time") == time &&
        out.opt("days") == days && out.opt("instruction_hash") == digest(text)
}
