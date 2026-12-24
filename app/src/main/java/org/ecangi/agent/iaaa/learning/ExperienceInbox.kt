package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.deepmemory.CommitGate
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/** One finished request, before it is counted. */
data class Observation(val day: LocalDate, val part: DayPart, val outcomes: Map<String, Outcome>,
                       val id: String = CountedIds.next()) {
    fun said() = CountedIds.Said(day, part, outcomes.filterKeys(ExperienceStore::validTool))
}

/**
 * Observations that could not be counted yet: the counts were unreadable, storage failed, or a restore was running
 * (audit AL-MEM-02). Kept sealed on disk and counted exactly once later ([ExperienceStore.absorb]).
 */
class ExperienceInbox(private val file: File) {
    companion object {
        const val FILE_NAME = "learning_inbox.json"
    }

    fun load(): List<Observation> {
        var out = emptyList<Observation>()
        SecureJson.read(file) { text ->
            val rows = JSONArray(text)
            out = List(rows.length()) { decode(rows.getJSONObject(it)) }
        }
        return out
    }

    /** [gate] decides at the last step of the save; false = it refused and the file is as it was. */
    fun add(o: Observation, gate: CommitGate = CommitGate.ALWAYS): Boolean {
        val waiting = load()
        return waiting.any { it.id == o.id } || save(waiting + o, gate)
    }

    /** Forgets only what was counted. */
    fun remove(ids: Set<String>) {
        val waiting = load()
        if (waiting.any { it.id in ids }) save(waiting.filterNot { it.id in ids })
    }

    private fun save(rows: List<Observation>, gate: CommitGate = CommitGate.ALWAYS): Boolean {
        file.parentFile?.mkdirs()
        return SecureJson.writeWhen(file, JSONArray().apply { rows.forEach { put(encode(it)) } }.toString(), gate)
    }

    private fun encode(o: Observation) = JSONObject()
        .put("id", o.id).put("day", o.day.toString()).put("part", o.part.name)
        .put("outcomes", JSONObject().apply { o.outcomes.forEach { (tool, end) -> put(tool, end.name) } })

    private fun decode(o: JSONObject): Observation {
        val ends = o.getJSONObject("outcomes")
        return Observation(LocalDate.parse(o.getString("day")), DayPart.valueOf(o.getString("part")),
            ends.keys().asSequence().associateWith { Outcome.valueOf(ends.getString(it)) }, o.getString("id"))
    }
}
