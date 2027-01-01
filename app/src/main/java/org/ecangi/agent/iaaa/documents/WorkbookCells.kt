package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.TextDocuments.xml
import org.json.JSONObject

/**
 * Changes single cells of an Excel file he attached: the cell keeps its look, the other cells keep everything. The
 * numbers that formulas showed before are removed, so Excel calculates them again and no old total stays on screen.
 */
internal class WorkbookCells(private val parts: MutableMap<String, String>) {
    private companion object {
        const val BOOK = "xl/workbook.xml"
        const val LINKS = "xl/_rels/workbook.xml.rels"
        const val CHAIN = "xl/calcChain.xml"
        const val SHOWN = 4_000
        val SHEET = Regex("<(?:\\w+:)?sheet\\s[^>]*>")
        val LINK = Regex("<(?:\\w+:)?Relationship\\s[^>]*>")
        val CELL = Regex("<c(\\s[^>]*?)?(?:/>|>(.*?)</c>)", RegexOption.DOT_MATCHES_ALL)
        val ROW = Regex("<row(\\s[^>]*?)?(?:/>|>(.*?)</row>)", RegexOption.DOT_MATCHES_ALL)
        val VALUE = Regex("<v>([^<]*)</v>")
        val FORMULA = Regex("<f(?:\\s[^>]*)?(?:/>|>([^<]*)</f>)")
        val CALCULATED = Regex("(<f(?:\\s[^>]*)?(?:/>|>[^<]*</f>))\\s*<v>[^<]*</v>")
        val CALCULATION = Regex("<calcPr(?:\\s[^>]*)?/>")
        fun attribute(tag: String, name: String): String =
            Regex("\\s$name=\"([^\"]*)\"").find(tag)?.groupValues?.get(1)?.let(OfficeWords::plain).orEmpty()
    }

    /** The name of each sheet and the part that holds it, in the order of its tabs. */
    val sheets: Map<String, String> by lazy {
        val targets = LINK.findAll(parts[LINKS].orEmpty()).associate {
            attribute(it.value, "Id") to attribute(it.value, "Target").removePrefix("/xl/").removePrefix("xl/")
        }
        SHEET.findAll(parts[BOOK].orEmpty()).mapNotNull { tag ->
            targets[attribute(tag.value, "r:id")]?.let { attribute(tag.value, "name") to "xl/$it" }
        }.filter { it.second in parts }.toMap()
    }

    fun set(change: DocumentChange) {
        val path = requireNotNull(if (change.sheet.isBlank() && sheets.size == 1) sheets.values.first()
            else sheets[change.sheet]) { "حدّد اسم الورقة: " + sheets.keys.joinToString("، ") }
        val at = CellAddress.of(change.cell)
        val sheet = parts.getValue(path)
        val old = cell(sheet, change.cell)
        require(old == null || "t=\"shared\"" !in old.value || " ref=" !in old.groupValues[2]) {
            "معادلة هذه الخلية تعتمد عليها خلايا أخرى: ${change.cell}"
        }
        val written = written(change, old?.let { attribute(" " + it.groupValues[1], "s") }.orEmpty())
        parts[path] = if (old != null) sheet.replaceRange(old.range, written) else added(sheet, at, written)
        recalculate()
    }

    /** The cells with something in them, "B2 = 40", as much as fits. */
    fun shown(name: String): List<String> {
        val shared = OfficeWords.paragraphs(parts["xl/sharedStrings.xml"].orEmpty())
        return CELL.findAll(parts[sheets.getValue(name)].orEmpty()).mapNotNull { cell ->
            val body = cell.groupValues[2]
            val value = VALUE.find(body)?.groupValues?.get(1)?.let(OfficeWords::plain)
            val text = when {
                "t=\"s\"" in cell.groupValues[1] -> shared.getOrNull(value?.toIntOrNull() ?: -1)
                "<is>" in body -> OfficeWords.paragraphs(body).joinToString("")
                else -> value
            }
            val formula = FORMULA.find(body)?.let { "(=" + OfficeWords.plain(it.groupValues[1]) + ")" }
            listOfNotNull(text, formula).takeIf { it.isNotEmpty() }
                ?.joinToString(" ", attribute(cell.value.substringBefore('>'), "r") + " = ")
        }.take(SHOWN).toList()
    }

    private fun cell(sheet: String, reference: String): MatchResult? =
        CELL.findAll(sheet).firstOrNull { attribute(it.value.substringBefore('>'), "r") == reference }

    private fun written(change: DocumentChange, style: String): String {
        val look = if (style.isEmpty()) "" else " s=\"${xml(style)}\""
        val start = "<c r=\"${change.cell}\"$look"
        return when (val value = change.given.get("value")) {
            is Boolean -> "$start t=\"b\"><v>${if (value) 1 else 0}</v></c>"
            is Number -> "$start><v>$value</v></c>"
            is JSONObject -> "$start><f>${xml(SheetFormula.of(value.getString("formula"), false).text)}</f></c>"
            JSONObject.NULL -> "$start/>"
            else -> "$start t=\"inlineStr\"><is><t xml:space=\"preserve\">${xml(value.toString())}</t></is></c>"
        }
    }

    private fun added(sheet: String, at: CellAddress, written: String): String {
        val rows = ROW.findAll(sheet).toList()
        val row = rows.firstOrNull { attribute(it.value.substringBefore('>'), "r") == at.row.toString() }
        return if (row != null) inRow(sheet, row, at, written) else newRow(sheet, rows, at, written)
    }

    private fun inRow(sheet: String, row: MatchResult, at: CellAddress, written: String): String {
        val body = row.groupValues[2]
        val next = CELL.findAll(body).firstOrNull {
            CellAddress.of(attribute(it.value.substringBefore('>'), "r")).column > at.column
        }
        val place = next?.range?.first ?: body.length
        val cells = body.substring(0, place) + written + body.substring(place)
        return sheet.replaceRange(row.range, "<row${row.groupValues[1]}>$cells</row>")
    }

    private fun newRow(sheet: String, rows: List<MatchResult>, at: CellAddress, written: String): String {
        val line = "<row r=\"${at.row}\">$written</row>"
        val after = rows.firstOrNull { (attribute(it.value.substringBefore('>'), "r").toIntOrNull() ?: 0) > at.row }
        val whole = sheet.replaceFirst("<sheetData/>", "<sheetData></sheetData>")
        val place = after?.range?.first ?: whole.indexOf("</sheetData>")
        require(place >= 0) { "تعذّر فتح هذه الورقة" }
        return whole.substring(0, place) + line + whole.substring(place)
    }

    private fun recalculate() {
        sheets.values.forEach { path -> parts[path] = CALCULATED.replace(parts.getValue(path), "$1") }
        val book = CALCULATION.replace(parts.getValue(BOOK), "")
        // The schema wants calcPr after the sheets and the defined names.
        val before = if ("</definedNames>" in book) "</definedNames>" else "</sheets>"
        parts[BOOK] = book.replaceFirst(before, "$before<calcPr calcId=\"0\" fullCalcOnLoad=\"1\"/>")
        if (parts.remove(CHAIN) == null) return
        listOf("[Content_Types].xml", LINKS).forEach { path ->
            parts[path] = parts.getValue(path).replace(Regex("<(?:Override|Relationship)\\s[^>]*calcChain[^>]*/>"), "")
        }
    }
}
