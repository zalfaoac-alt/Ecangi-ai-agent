package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONArray
import org.json.JSONObject

/**
 * The mind writes as it speaks: free Markdown, with the number of a page it read after what it took from that page.
 * Eagle itself turns that into the form its checks and its screen use. Which pages were read, and what was done, comes
 * from the record of the tools, never from fields the mind fills in. Under a closing line === the mind may add, for the
 * app only, the sentence of a page that states a figure, and what it says it did.
 */
internal object FreeAnswer {
    /** What stood under the closing line. [done] null: nothing was said about actions. */
    data class Notes(val quotes: List<Pair<Int, String>> = emptyList(), val done: List<String>? = null,
                     val apps: List<String> = emptyList(), val current: Boolean = false, val unread: Boolean = false)

    /** A sentence that names a page in which Eagle itself did not find it. */
    data class Lost(val claim: String, val page: Int)

    private val LINE = Regex("^={3,}\\s*$")
    private val QUOTE = Regex("^[-*]?\\s*\\[(\\d{1,3})]\\s*[:：-]?\\s*(.+)$")
    private val FIELD = Regex("^[-*]?\\s*(done|apps|current|unread)\\s*[:：]\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val MARKER = Regex("\\[(\\d{1,3})]")
    private const val OUTER = "\"'“”«»„` "
    /** What three digits can number; a longer report than this does not exist in practice. */
    const val MOST = 999
    private val CLAIMS = setOf("fact", "analysis")

    /** The pages of this reply in the order they were read: the first is 1. */
    fun pages(records: List<ToolExecutionRecord>): List<String> = AnswerSourceFlow().sessionSources(records)
        .keys.toList()

    /** What the model is shown beside a page it has just read: the number to put after what it takes from it. */
    fun citeAs(record: ToolExecutionRecord, records: List<ToolExecutionRecord>): JSONObject? {
        val own = pages(listOf(record)).ifEmpty { return null }
        val all = pages(records)
        return JSONObject().apply { own.forEach { id -> put(id, "[${all.indexOf(id) + 1}]") } }
    }

    /** Is this already the app's own form (or an old list of claims), and not free text? */
    fun isForm(raw: String): Boolean = AnswerEnvelopeParser.parse(raw) is AnswerEnvelopeParser.Parsed.Ok ||
        AnswerEnvelopeParser.looksLikeEnvelope(raw) && raw.contains("\"answer\"") ||
        AnswerEnvelopeParser.isLegacyClaimsArray(raw) && isClaims(raw)

    /** The older form: a list whose every entry is a claim with its kind and its text. */
    private fun isClaims(raw: String): Boolean = runCatching {
        val all = JSONArray(raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim())
        all.length() > 0 && (0 until all.length()).all { i -> all.getJSONObject(i).let {
            it.optString("type") in CLAIMS && it.has("text") } }
    }.getOrDefault(false)

    /** The answer he reads, and the notes under it. A heading underlined with === is part of the answer. */
    fun parts(raw: String): Pair<String, Notes> {
        val lines = raw.replace("\r\n", "\n").trim().split('\n')
        val at = lines.indexOfLast { LINE.matches(it.trim()) }
        val under = if (at < 0) emptyList() else lines.drop(at + 1).map { it.trim() }.filter { it.isNotEmpty() }
        if (at < 0 || under.any { QUOTE.find(it) == null && FIELD.find(it) == null }) return raw.trim() to Notes()
        fun field(name: String) = under.firstNotNullOfOrNull {
            l -> FIELD.find(l)?.takeIf { it.groupValues[1].equals(name, true) } }?.groupValues?.get(2)
        fun names(name: String) = field(name)?.lowercase(java.util.Locale.ROOT)?.split(',', '،', ' ')
            ?.map { it.trim(*OUTER.toCharArray(), '.', '[', ']') }?.filter {
                it.matches(Regex("[a-z0-9_-]{1,80}")) && it != "none" }
        fun yes(name: String) = field(name)?.trim()?.lowercase(java.util.Locale.ROOT)?.startsWith("y") == true
        val quotes = under.mapNotNull { l -> QUOTE.find(l)?.let { it.groupValues[1].toInt() to it.groupValues[2]
            .trim(*OUTER.toCharArray()) } }
        return lines.take(at).joinToString("\n").trim() to Notes(
            quotes.filter { it.second.isNotEmpty() }, names("done"),
            names("apps").orEmpty(), yes("current"), yes("unread"))
    }

    /**
     * The app's own form of a free answer: every sentence that names a page gets its own numbers and the passages of
     * that page that stand closest to it. Whether they really state it is judged afterwards, as for any answer.
     * [found] are passages an independent reading named for [lost] sentences.
     */
    fun form(raw: String, records: List<ToolExecutionRecord>, found: Map<Lost, String> = emptyMap()): String {
        if (raw.isBlank() || isForm(raw)) return raw
        val (body, notes) = parts(raw)
        val sources = AnswerSourceFlow().sessionSources(records)
        val out = JSONObject()
        // The language is the mind's own choice; the word "own" is read by nobody as a language to correct to.
        fun fields(answer: String, citations: JSONArray) = out
            .put("mode", if (sources.isEmpty()) "chat" else "research").put("answer", answer).put(
                "citations", citations)
            .put("apps", JSONArray(notes.apps)).put("current", notes.current).put("unread", notes.unread).put(
                "language", "own")
            .apply { notes.done?.let { put("claimed_actions", JSONArray(it)) } }.toString()
        val numbered = Numbering(sources, notes, found)
        return if (sources.isEmpty()) fields(body, JSONArray()) else fields(numbered.rewrite(CitationMarkers.normalize(body)), numbered.citations())
    }

    /** The sentences whose page was named but where nothing close to them was found by letters and figures alone. */
    fun lost(raw: String, records: List<ToolExecutionRecord>): List<Lost> {
        if (raw.isBlank() || isForm(raw)) return emptyList()
        val (body, notes) = parts(raw)
        val sources = AnswerSourceFlow().sessionSources(records)
        return if (sources.isEmpty()) emptyList()
            else Numbering(sources, notes, emptyMap()).also { it.rewrite(CitationMarkers.normalize(body)) }.lost
    }

    private class Numbering(sources: Map<String, String>, private val notes: Notes, private val found: Map<Lost,
        String>) {
        private val ids = sources.keys.toList()
        private val passages = PagePassages(sources)
        private val given = LinkedHashMap<Pair<Int, List<String>>, Int>()
        private val missing = LinkedHashSet<Lost>()
        val lost: List<Lost> get() = missing.toList()

        fun rewrite(body: String): String {
            val out = StringBuilder(); var cursor = 0
            for (sentence in SentenceSplitter.split(body)) {
                val at = body.indexOf(sentence, cursor)
                if (at < 0 || MARKER.find(sentence) == null) continue
                out.append(body, cursor, at)
                val claim = CitedAnswerVerifier.stripMarkers(sentence)
                out.append(LiteralSpans.prose(sentence) { part -> MARKER.replace(part) {
                    m -> number(claim, m.groupValues[1].toInt()) } })
                cursor = at + sentence.length
            }
            return out.append(body, cursor, body.length).toString()
        }

        /** The new number of this sentence's evidence; a page that was never read has none, and the number goes. */
        private fun number(claim: String, page: Int): String {
            val id = ids.getOrNull(page - 1) ?: return ""
            val own = notes.quotes.filter { it.first == page }.map { it.second }
            val near = found[Lost(claim, page)]?.let(::listOf) ?: passages.near(claim, id, own)
            if (near.isEmpty()) missing += Lost(claim, page)
            val key = page to near
            val n = given[key] ?: if (given.size < MOST) (given.size + 1).also { given[key] = it }
                else given.entries.lastOrNull { it.key.first == page }?.value
            return if (n == null) "" else "[$n]"
        }

        fun citations() = JSONArray().apply {
            given.forEach { (key, n) -> key.second.ifEmpty { listOf(null) }.forEach { quote ->
                put(JSONObject().put("n", n).put("sourceId", ids[key.first - 1]).put("quote", quote ?: JSONObject.NULL))
            } }
        }
    }
}
