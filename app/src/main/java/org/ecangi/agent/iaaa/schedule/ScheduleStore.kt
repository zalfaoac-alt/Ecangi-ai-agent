package org.ecangi.agent.iaaa.schedule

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
                     val missed: Boolean = false)

    companion object {
        private val LOCK = Any()
        fun timeOfDay(s: String): LocalTime? = runCatching { LocalTime.parse(s.trim().padStart(5, '0')) }.getOrNull()

        /** Next time a daily entry runs, strictly after [now]. */
        fun nextDaily(now: LocalDateTime, time: LocalTime): LocalDateTime =
            now.toLocalDate().atTime(time).let { if (it.isAfter(now)) it else it.plusDays(1) }

        fun encode(e: Entry): JSONObject = JSONObject().put("id", e.id).put("daily", e.daily).put("time", e.time).put("text", e.text)
            .put("enabled", e.enabled).put("lastRun", e.lastRun).put("lastResult", e.lastResult).put("missed", e.missed)

        fun decode(o: JSONObject) = Entry(o.getString("id"), o.optBoolean("daily"), o.optString("time"), o.optString("text"),
            o.optBoolean("enabled", true), o.optString("lastRun"), o.optString("lastResult"), o.optBoolean("missed"))
    }

    fun all(): List<Entry> = synchronized(LOCK) { read() }
    fun get(id: String): Entry? = synchronized(LOCK) { read().firstOrNull { it.id == id } }

    fun add(daily: Boolean, time: String, text: String): Entry = synchronized(LOCK) {
        Entry(UUID.randomUUID().toString().take(8), daily, time, text.trim()).also { write(read() + it) }
    }

    fun update(id: String, change: (Entry) -> Entry): Entry? = synchronized(LOCK) {
        val list = read()
        val e = list.firstOrNull { it.id == id } ?: return@synchronized null
        val n = change(e)
        write(list.map { if (it.id == id) n else it })
        n
    }

    private fun read(): List<Entry> = if (!file.exists()) emptyList() else runCatching {
        val a = JSONArray(file.readText()); (0 until a.length()).map { decode(a.getJSONObject(it)) }
    }.getOrElse { runCatching { file.renameTo(File(file.path + ".damaged-" + System.currentTimeMillis())) }; emptyList() }

    private fun write(list: List<Entry>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(JSONArray().apply { list.forEach { put(encode(it)) } }.toString())
        java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }
}
