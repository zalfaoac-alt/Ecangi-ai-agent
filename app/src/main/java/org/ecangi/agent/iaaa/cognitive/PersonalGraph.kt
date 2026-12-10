package org.ecangi.agent.iaaa.cognitive

import android.content.Context
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject

/**
 * Brain layer 2 (owner's request, Dec 11 2026): connect what he said at different times. Every memory record that
 * names a person, project, place or organisation links them; asking about one brings back what is linked to it, two
 * steps away at most. Nothing new is stored: the links are read from his own notes ([about: …] tags written by
 * remember), confirmed facts and projects, so the graph is always as current, private and backed up as they are.
 */
object PersonalGraph {
    data class Record(val text: String, val source: String)
    data class Linked(val name: String, val via: String, val records: List<Record>)
    data class Result(val direct: Map<String, List<Record>>, val linked: List<Linked>)

    private val ABOUT = Regex("\\[about:\\s*([^\\]]+)]")
    const val MAX_DIRECT = 8
    const val MAX_LINKED = 6

    /** Pure: the names a record is tagged with ([about: A; B]). */
    fun tags(text: String): List<String> = ABOUT.findAll(text).flatMap { m -> m.groupValues[1].split(';', '،', ',') }
        .map { it.trim() }.filter { it.length in 2..60 }.distinctBy { it.lowercase() }.toList()

    private fun mentions(r: Record, name: String) =
        tags(r.text).any { it.equals(name, true) } || r.text.contains(name, ignoreCase = true)

    /** Pure: records about [names], and the other names those records link to with their own records. */
    fun connect(names: List<String>, records: List<Record>): Result {
        val asked = names.map { it.trim() }.filter { it.length >= 2 }.distinctBy { it.lowercase() }
        val direct = asked.associateWith { n -> records.filter { mentions(it, n) }.take(MAX_DIRECT) }
        val seen = asked.map { it.lowercase() }.toMutableSet()
        val linked = mutableListOf<Linked>()
        for ((name, rs) in direct) for (r in rs) for (other in tags(r.text)) {
            if (!seen.add(other.lowercase()) || linked.size >= MAX_LINKED) continue
            val about = records.filter { it !== r && mentions(it, other) }.take(4)
            if (about.isNotEmpty()) linked += Linked(other, name, about)
        }
        return Result(direct, linked)
    }

    fun json(r: Result): String {
        fun list(rs: List<Record>) = JSONArray().also { a -> rs.forEach { a.put(it.text.take(400)) } }
        return JSONObject()
            .put("about", JSONObject().also { o -> r.direct.forEach { (n, rs) -> o.put(n, list(rs)) } })
            .put("linked", JSONArray().also { a -> r.linked.forEach { l ->
                a.put(JSONObject().put("name", l.name).put("linked_through", l.via).put("records", list(l.records))) } })
            .put("note", "His own notes, confirmed facts and projects only. Use links that matter; never invent one.")
            .toString()
    }

    class Tool(private val context: Context, private val memory: SovereignMemory) : NativeTool {
        override val definition = ToolDefinition("connect_dots",
            "Find what the owner's memory links to people, projects, places or organisations he has mentioned before " +
                "(two steps away at most), to connect today's request with what he said earlier.",
            JSONObject("""{"type":"object","properties":{"names":{"type":"array","items":{"type":"string"},"description":"Names of people, projects, places or organisations"}},"required":["names"]}"""))

        override suspend fun execute(arguments: JSONObject): String {
            val names = arguments.optJSONArray("names")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            if (names.none { it.isNotBlank() }) return JSONObject().put("status", "error").put("reason", "no names").toString()
            val records = memory.recallAll().map { Record(it.key + ": " + it.value, "note") } +
                org.ecangi.agent.iaaa.deepmemory.DeepMemory.confirmed(context).map { Record(it.text, "fact") } +
                runCatching { org.ecangi.agent.iaaa.projects.ProjectTools.store(context).all() }.getOrDefault(emptyList())
                    .map { Record(org.ecangi.agent.iaaa.projects.ProjectStore.brief(it), "project") }
            return json(connect(names, records))
        }
    }
}
