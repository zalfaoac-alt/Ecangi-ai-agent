package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.components.ChartSpec
import org.json.JSONObject

/** Once structured values are validated, escape them for the intended reader. */
internal object TextDocuments {
    fun content(request: DocumentRequest): String = when (request.format) {
        DocumentFormat.CSV -> request.table!!.allRows.joinToString("\r\n", postfix = "\r\n") { row ->
            row.joinToString(",", transform = ::csvCell)
        }
        DocumentFormat.JSON -> JSONObject().put("title", request.title).put("content", request.content).toString(2)
        DocumentFormat.MD -> markdown(request)
        DocumentFormat.HTML -> html(request)
        else -> error("Not a text format")
    }

    private fun csvCell(value: Any): String {
        val text = value.toString()
        // Excel can execute formulas inside quoted CSV cells. Preserve ordinary numbers as numbers.
        val safe = if (value is String && text.trimStart().firstOrNull() in listOf('=', '+', '-', '@') &&
            text.trim().toBigDecimalOrNull() == null) "'$text" else text
        return if (safe.any { it in ",\"\r\n" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }

    private fun markdown(request: DocumentRequest): String = buildString {
        appendLine("# ${md(request.title)}")
        request.blocks.forEach { block ->
            appendLine()
            when (block) {
                is DocumentBlock.Heading -> appendLine("${"#".repeat(block.level)} ${md(block.text)}")
                is DocumentBlock.Paragraph -> appendLine(md(block.text))
                is DocumentBlock.Bullets -> block.items.forEach { appendLine("- ${md(it)}") }
                is DocumentBlock.Chart -> { appendLine(md(block.spec.title)); appendLine(); append(table(numbers(block.spec))); source(block.spec, ::md) }
                is DocumentBlock.Table -> append(table(block.data))
            }
        }
    }

    private fun table(data: DocumentTable) = buildString {
        val columns = data.allRows.first().size
        appendLine(mdRow(data.header.ifEmpty { List(columns) { "" } }))
        appendLine(mdRow(List(columns) { "---" }))
        data.rows.forEach { appendLine(mdRow(it)) }
    }

    /** The numbers of a chart as a table: a text file has no drawing, and no number may be lost. */
    internal fun numbers(chart: ChartSpec) = DocumentTable(listOf(chart.unit) + chart.series.map { it.name },
        chart.labels.mapIndexed { at, label -> listOf(label) + chart.series.map { ChartSpec.shown(it.values[at]) } })

    private fun StringBuilder.source(chart: ChartSpec, safe: (String) -> String) {
        if (chart.source.isNotBlank()) { appendLine(); appendLine(safe(chart.source)) }
    }

    private fun mdRow(row: List<Any>) = row.joinToString(" | ", "| ", " |") {
        md(it.toString()).replace(Regex("\r\n|\r|\n"), "<br>")
    }

    private fun md(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .fold(StringBuilder()) { out, ch ->
            if (ch == 0x60.toChar() || ch in "\\*_{}[]()#!|~+") out.append('\\')
            out.append(ch)
        }.toString()

    private fun html(request: DocumentRequest): String = buildString {
        appendLine("<!doctype html><html><head><meta charset=\"utf-8\"><title>${xml(request.title)}</title></head>")
        appendLine("<body dir=\"auto\"><h1 dir=\"auto\">${xml(request.title)}</h1>")
        request.blocks.forEach { block ->
            when (block) {
                is DocumentBlock.Heading -> appendLine("<h${block.level} dir=\"auto\">${xml(block.text)}</h${block.level}>")
                is DocumentBlock.Paragraph -> appendLine("<p dir=\"auto\">${xml(block.text)}</p>")
                is DocumentBlock.Bullets -> {
                    appendLine("<ul>")
                    block.items.forEach { appendLine("<li dir=\"auto\">${xml(it)}</li>") }
                    appendLine("</ul>")
                }
                is DocumentBlock.Table -> append(htmlTable(block.data))
                is DocumentBlock.Chart -> appendLine("<figure><figcaption dir=\"auto\">${xml(block.spec.title)}</figcaption>" +
                    htmlTable(numbers(block.spec)) + "<p dir=\"auto\">${xml(block.spec.source)}</p></figure>")
            }
        }
        appendLine("</body></html>")
    }

    private fun htmlTable(data: DocumentTable) = buildString {
        appendLine("<table>")
        if (data.header.isNotEmpty()) appendLine("<thead>${htmlRow(data.header, "th")}</thead>")
        appendLine("<tbody>")
        data.rows.forEach { appendLine(htmlRow(it, "td")) }
        appendLine("</tbody></table>")
    }

    private fun htmlRow(row: List<Any>, tag: String) = row.joinToString("", "<tr>", "</tr>") {
        "<$tag dir=\"auto\">${xml(it.toString())}</$tag>"
    }

    fun xml(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")
}
