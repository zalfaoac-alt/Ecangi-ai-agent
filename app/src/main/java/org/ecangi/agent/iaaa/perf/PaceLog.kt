package org.ecangi.agent.iaaa.perf

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.StorageRecovery
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/** The speed of the last [DAYS] days, on the phone only. A damaged file is kept aside and counting starts again. */
internal class PaceLog(private val file: File, private val build: String = "") {
    private val lock = StorageRecovery.lockOf(file)

    /** What was measured on one day under one version of Eagle, so an update can be compared with what came before. */
    data class Sample(val day: LocalDate, val build: String, val pace: PaceDay)

    fun samples(): List<Sample> = synchronized(lock) { read() }.optJSONObject(BY_DAY)?.let { all ->
        all.keys().asSequence().mapNotNull { key ->
            runCatching { Sample(dayOf(key), key.substringAfter(' ', ""), PaceDay.of(all.getJSONObject(key))) }.getOrNull()
        }.sortedBy { it.day }.toList()
    }.orEmpty()

    fun days(): Map<LocalDate, PaceDay> = samples().groupBy { it.day }
        .mapValues { (_, all) -> all.fold(PaceDay()) { sum, one -> sum + one.pace } }.toSortedMap()

    private fun dayOf(key: String): LocalDate = LocalDate.parse(key.substringBefore(' '))
    private fun key(day: LocalDate) = if (build.isEmpty()) day.toString() else "$day $build"

    /** false = not kept (a full phone, for example); the caller still has [more] and adds it next time. */
    fun add(day: LocalDate, more: PaceDay): Boolean = change { all ->
        all.put(key(day), ((all.optJSONObject(key(day))?.let(PaceDay::of) ?: PaceDay()) + more).json())
        all.keys().asSequence().toList().filter { old ->
            runCatching { dayOf(old).isBefore(day.minusDays(DAYS)) }.getOrDefault(true)
        }.forEach(all::remove)
    }

    /** Counts what was used since the last reading. The first reading only marks the start. */
    fun used(day: LocalDate, now: PhoneUse): Boolean = synchronized(lock) {
        val root = read()
        val before = root.optJSONObject(LAST_USE)?.let(PhoneUse::of)
        val all = root.optJSONObject(BY_DAY) ?: JSONObject().also { root.put(BY_DAY, it) }
        if (before != null) {
            val today = all.optJSONObject(key(day))?.let(PaceDay::of) ?: PaceDay()
            all.put(key(day), (today + PaceDay(use = now.since(before))).json())
        }
        write(root.put(LAST_USE, now.json()))
    }

    private fun change(edit: (JSONObject) -> Unit): Boolean = synchronized(lock) {
        val root = read()
        edit(root.optJSONObject(BY_DAY) ?: JSONObject().also { root.put(BY_DAY, it) })
        write(root)
    }

    private fun write(root: JSONObject): Boolean =
        runCatching { StorageRecovery.writeAtomically(file, root.toString()) }.isSuccess

    private fun read(): JSONObject = if (!file.exists()) JSONObject() else runCatching { JSONObject(file.readText()) }
        .getOrElse { StorageRecovery.moveAside(file, tr("سجل السرعة")); JSONObject() }

    companion object {
        const val DAYS = 30L
        const val NAME = "pace.json"
        private const val BY_DAY = "days"
        private const val LAST_USE = "lastUse"
    }
}
