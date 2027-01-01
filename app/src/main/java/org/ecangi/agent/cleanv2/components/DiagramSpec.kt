package org.ecangi.agent.cleanv2.components

import org.json.JSONArray
import org.json.JSONObject

/**
 * Boxes and arrows inside an answer: a workflow, a process, a technical structure. Written as a fenced block named
 * "diagram" holding {"title":…,"nodes":[{"id","text"}],"edges":[{"from","to","text"}]}, or as a simple mermaid
 * flowchart. Anything that does not parse stays an ordinary code block, so nothing is hidden.
 */
internal data class DiagramSpec(val title: String, val nodes: List<Node>, val edges: List<Edge>) {
    data class Node(val id: String, val text: String, val decision: Boolean = false)
    data class Edge(val from: Int, val to: Int, val text: String = "")

    /** The row of each box: one below the latest box that leads to it; an arrow that closes a loop is not followed. */
    fun rows(): List<Int> {
        val row = IntArray(nodes.size)
        val forward = edges.filter { it.from != it.to && !leads(it.to, it.from, it) }
        repeat(nodes.size) { forward.forEach { row[it.to] = maxOf(row[it.to], row[it.from] + 1) } }
        return row.toList()
    }

    /** Whether [from] reaches [to] through arrows written before [limit]: then [limit] only closes a loop. */
    private fun leads(from: Int, to: Int, limit: Edge): Boolean {
        val earlier = edges.subList(0, edges.indexOf(limit))
        val seen = mutableSetOf(from)
        val open = ArrayDeque(listOf(from))
        while (open.isNotEmpty()) {
            val at = open.removeFirst()
            if (at == to) return true
            earlier.filter { it.from == at }.forEach { if (seen.add(it.to)) open.add(it.to) }
        }
        return false
    }

    /** Each arrow as "this → that". */
    fun links(): List<String> = edges.map { edge ->
        nodes[edge.from].text + (if (edge.text.isBlank()) "" else " (${edge.text})") + " → " + nodes[edge.to].text
    }.ifEmpty { nodes.map { it.text } }

    /** The same picture in words, for a screen reader. */
    fun spoken(): String = (listOf(title) + links()).filter { it.isNotBlank() }.joinToString(". ")

    companion object {
        const val MAX_NODES = 24
        private const val MAX_EDGES = 48
        private const val MAX_TEXT = 90

        fun parse(text: String): DiagramSpec? = runCatching {
            val json = JSONObject(text.trim())
            val rows = json.getJSONArray("nodes").objects()
            val nodes = rows.map { Node(it.getString("id"), it.getString("text").trim().take(MAX_TEXT),
                it.optString("type") == "decision") }
            build(json.optString("title"), nodes, (json.optJSONArray("edges") ?: JSONArray()).objects()
                .map { Triple(it.getString("from"), it.getString("to"), it.optString("text")) })
        }.getOrNull()

        private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

        private fun build(title: String, nodes: List<Node>, links: List<Triple<String, String, String>>): DiagramSpec? {
            val place = nodes.withIndex().associate { it.value.id to it.index }
            val sound = nodes.isNotEmpty() && nodes.size <= MAX_NODES && links.size <= MAX_EDGES &&
                place.size == nodes.size && nodes.none { it.text.isBlank() } &&
                links.all { it.first in place && it.second in place }
            return if (!sound) null else DiagramSpec(title.take(ChartSpec.MAX_TITLE), nodes,
                links.map { (from, to, words) -> Edge(place.getValue(from), place.getValue(to), words.take(MAX_TEXT)) }
                    .distinct())
        }

        private val HEAD = Regex("(?:graph|flowchart)(?:\\s+(?:TD|TB|BT|LR|RL))?\\s*;?", RegexOption.IGNORE_CASE)

        /** The common part of a mermaid flowchart: boxes, arrows and words on arrows; any other line refuses it all. */
        fun mermaid(text: String): DiagramSpec? = runCatching {
            val lines = text.lines().map { it.trim().trimEnd(';').trim() }
                .filter { it.isNotEmpty() && !it.startsWith("%%") }
            require(lines.isNotEmpty() && HEAD.matches(lines.first()))
            val reader = MermaidReader(MAX_TEXT)
            lines.drop(1).forEach(reader::line)
            build("", reader.nodes.values.toList(), reader.links)
        }.getOrNull()
    }
}

/** Reads "A[Text] -->|word| B{Question?} --> C" line by line; throws on anything else. */
private class MermaidReader(private val longest: Int) {
    val nodes = LinkedHashMap<String, DiagramSpec.Node>()
    val links = ArrayList<Triple<String, String, String>>()

    fun line(text: String) {
        var link: MatchResult? = null
        var previous = ""
        var at = 0
        do {
            val box = requireNotNull(ONE_BOX.find(text, at)?.takeIf { it.range.first == at }) { "not a box" }
            val id = keep(box)
            link?.let { links += Triple(previous, id, words(it)) }
            previous = id
            at = box.range.last + 1
            link = LINK.find(text, at)?.takeIf { it.range.first == at }
            at = link?.let { it.range.last + 1 } ?: at
        } while (link != null)
        require(at >= text.length) { "something else follows" }
    }

    private fun keep(box: MatchResult): String {
        val (id, bracket, label) = box.destructured
        val shown = label.replace(BREAK, " ").trim().take(longest)
        if (shown.isNotEmpty() || id !in nodes)
            nodes[id] = DiagramSpec.Node(id, shown.ifEmpty { id }, bracket == "{")
        return id
    }

    private fun words(link: MatchResult) = link.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty().trim()

    private companion object {
        const val OPEN = "(\\[\\(|\\(\\(|\\(\\[|\\[|\\(|\\{)"
        const val CLOSE = "(?:\\)\\]|\\)\\)|\\]\\)|\\]|\\)|\\})"
        val ONE_BOX = Regex("([\\w-]*\\w)\\s*(?:$OPEN\\s*\"?(.*?)\"?\\s*$CLOSE)?")
        val LINK = Regex("\\s*(?:--\\s+([^->|]+?)\\s+-->|(?:-->|---|-\\.->|==>)(?:\\s*\\|\"?([^|]*?)\"?\\|)?)\\s*")
        val BREAK = Regex("<br\\s*/?>")
    }
}
