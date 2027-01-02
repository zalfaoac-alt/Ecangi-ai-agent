package org.ecangi.agent.iaaa.research

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cite.ArithmeticReceipts
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.NumberTokens
import org.ecangi.agent.iaaa.cite.SentenceSplitter
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/** Strict projection of quoted rows; model proposals are not measurements until tied back to page text. */
internal object ResearchMeasurements {
    data class Row(val scope: String, val unit: String, val period: String, val value: String, val number: BigDecimal,
                   val publisher: String, val url: String, val sourceId: String, val quote: String)
    data class Change(val row: Row, val base: Row, val percent: String)
    private fun normalize(s: String) = s.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
    private fun containsField(quote: String, field: String): Boolean =
        Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(field) + "(?![\\p{L}\\p{N}])").containsMatchIn(quote)
    private fun Row.metric() = normalize(scope) to normalize(unit)

    fun measured(proposal: JSONObject?, page: DeepResearchEngine.Page, quote: String): Row? {
        proposal ?: return null
        if (proposal.opt("original") != true || page.publisher.isBlank()) return null
        fun field(key: String, max: Int) = (proposal.opt(key) as? String)?.trim()?.takeIf { it.length in 1..max }
        val scope = field("scope", 120) ?: return null
        val unit = field("unit", 40) ?: return null
        val period = field("period", 40) ?: return null
        val value = field("value", 25) ?: return null
        val origin = field("originQuote", 240) ?: return null
        // Self-declared publisher plus a visible statement of authorship; not independent validation of identity.
        if (origin.length < 12 || !containsField(origin, page.publisher) || !page.text.contains(origin) ||
            listOf(scope, unit, period, value).any { !containsField(quote, it) }) return null
        val canonical = NumberTokens.canonical(value) ?: return null
        if (NumberTokens.extract(quote) - NumberTokens.extract(period) != setOf(canonical)) return null
        return Row(scope, unit, period, value, BigDecimal(canonical), page.publisher, page.url, page.sourceId, quote)
    }

    fun conflicts(rows: List<Row>): List<List<Row>> = rows.distinctBy {
        listOf(it.sourceId, it.scope, it.unit, it.period, it.number) }
        .groupBy { it.metric() to normalize(it.period) }.values.filter { group ->
            group.any { a -> group.any { b ->
                a.sourceId != b.sourceId && normalize(a.publisher) != normalize(b.publisher) &&
                    a.url.toHttpUrlOrNull()?.host != b.url.toHttpUrlOrNull()?.host && a.number.compareTo(b.number) != 0
            } }
        }

    suspend fun changes(rows: List<Row>, dispatch: suspend (JSONObject) -> ToolExecutionRecord?): List<Change> {
        val metrics = rows.filter { Regex("(?:19|20)\\d{2}").matches(it.period) }.groupBy { it.metric() }
        val changes = mutableListOf<Change>()
        for (group in metrics.values) {
            val latest = group.maxOf { it.period }
            val prior = group.filter { it.period == (latest.toInt() - 1).toString() }
            for (end in group.filter { it.period == latest }.distinctBy { it.sourceId }) {
                val anchors = prior.filter { normalize(it.publisher) == normalize(end.publisher) }.ifEmpty { prior }
                if (anchors.map { it.number }.distinct().size != 1) continue
                val start = anchors.first()
                val a = start.number.toDouble()
                val b = end.number.toDouble()
                if (!a.isFinite() || !b.isFinite() || a <= 0 ||
                    BigDecimal.valueOf(a).compareTo(start.number) != 0 ||
                    BigDecimal.valueOf(b).compareTo(end.number) != 0) continue
                val delta = value(dispatch, "subtract", b, a) ?: continue
                val ratio = value(dispatch, "divide", delta, a) ?: continue
                val pct = value(dispatch, "multiply", ratio, 100.0) ?: continue
                changes += Change(end, start, BigDecimal.valueOf(pct).setScale(8, RoundingMode.HALF_EVEN)
                    .stripTrailingZeros().toPlainString())
            }
        }
        return changes
    }

    private suspend fun value(dispatch: suspend (JSONObject) -> ToolExecutionRecord?, op: String, a: Double,
        b: Double): Double? {
        val r = dispatch(JSONObject().put("operation", op).put("a", a).put("b", b))
        val proven = r != null && r.name == "arithmetic" && DeepResearchGate.receipt(r) != null
        val receipt = (if (proven) ArithmeticReceipts.parse(r.output) else null) ?: return null
        return receipt.result.toDouble().takeIf { receipt.operation == op &&
            receipt.a.compareTo(BigDecimal.valueOf(a)) == 0 && receipt.b.compareTo(BigDecimal.valueOf(b)) == 0 }
    }

    /** For the writer: the figures that disagree, so that he is given both with who says which. */
    fun told(groups: List<List<Row>>): String = if (groups.isEmpty()) "" else groups.joinToString("\n",
        prefix = "\nProven disagreements (same scope, unit and period). Give every figure with who says it:\n") {
            group ->
        group.distinct().joinToString(" | ") {
            "${it.publisher}: ${it.scope}, ${it.period}: ${it.value} ${it.unit} (${it.sourceId})" } }

    /**
     * A disagreement between sources stays visible whatever the writer did: a group whose figures do not all stand in
     * the report beside the one who says them (his page's number, or his name) is put under it, with the quotes. The
     * report itself is never thrown away for it.
     */
    fun withBothSides(text: String, groups: List<List<Row>>, changes: List<Change>, language: String): String {
        val reply = org.ecangi.agent.iaaa.StrictJson.objectOrNull(text) ?: return text
        val answer = reply.optString("answer")
        val cites = reply.optJSONArray("citations") ?: JSONArray()
        val source = (0 until cites.length()).mapNotNull { cites.optJSONObject(it) }.associate {
            it.optInt("n") to it.optString("sourceId") }
        val sentences = SentenceSplitter.split(answer).map { s ->
            Triple(NumberTokens.extract(CitedAnswerVerifier.stripMarkers(s)), CitedAnswerVerifier.markersIn(s)
                .map { source[it] }, s) }
        fun said(row: Row) = sentences.any { (figures, pages, words) ->
            NumberTokens.canonical(row.value) in figures && (row.sourceId in pages || containsField(
                words, row.publisher)) }
        val hidden = groups.filterNot { group -> group.all(::said) }
        if (answer.isBlank() || hidden.isEmpty()) return text
        var n = (0 until cites.length()).maxOfOrNull { cites.optJSONObject(it)?.optInt("n") ?: 0 } ?: 0
        val lines = hidden.flatten().distinct().map { r ->
            cites.put(JSONObject().put("n", ++n).put("sourceId", r.sourceId).put("quote", r.quote))
            val delta = changes.firstOrNull { it.row == r }?.let { " (${it.percent} %)" }.orEmpty()
            "- ${r.publisher}: ${r.scope}, ${r.period}: ${r.value} ${r.unit}$delta [$n]"
        }
        val heading = when (language) {
            "ar" -> "المصادر تختلف في هذه الأرقام للنطاق والوحدة والفترة نفسها:"
            "fr" -> "Les sources divergent sur ces chiffres, pour le même périmètre, la même unité et la même période :"
            else -> "Sources disagree on these figures for the same scope, unit and period:"
        }
        return reply.put("answer", answer + "\n\n" + (listOf(heading) + lines).joinToString("\n")).put(
            "citations", cites).toString()
    }
}
