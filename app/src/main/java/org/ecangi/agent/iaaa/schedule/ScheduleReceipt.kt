package org.ecangi.agent.iaaa.schedule

import org.json.JSONObject
import java.security.MessageDigest
import java.time.LocalDateTime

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
        out != null && out.opt("receipt") == SCHEMA && out.opt("operation") == tool &&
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
                val at = runCatching { LocalDateTime.parse((args.opt("when") as String).trim()) }.getOrNull() ?: return false
                if (at.second != 0 || at.nano != 0) return false
                time = at.toString()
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
