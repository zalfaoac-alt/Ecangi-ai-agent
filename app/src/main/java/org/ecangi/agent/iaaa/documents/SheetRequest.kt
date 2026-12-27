package org.ecangi.agent.iaaa.documents

import org.json.JSONObject

/** The sheets of a workbook: either one table (header, rows) or "sheets", each with a name, header and rows. */
internal object SheetRequest {
    private const val MAX_SHEETS = 20
    private const val MAX_NAME = 31
    private val FORBIDDEN = Regex("[\\[\\]:*?/\\\\\\p{Cntrl}]")

    /** The exact names the workbook writer uses; keep the editable source in the same identity space. */
    fun canonicalContent(content: JSONObject): JSONObject {
        val given = content.optJSONArray("sheets") ?: return content
        require(given.length() in 1..MAX_SHEETS) { "عدد الأوراق بين 1 و$MAX_SHEETS" }
        val names = HashSet<String>()
        for (index in 0 until given.length()) {
            val sheet = requireNotNull(given.optJSONObject(index)) { "كل ورقة يجب أن تكون كائنًا فيه rows" }
            sheet.put("name", unique(sheet.optString("name"), index, names))
        }
        return content
    }

    fun sheets(content: JSONObject, table: (JSONObject) -> DocumentTable): List<DocumentTable> {
        val canonical = canonicalContent(JSONObject(content.toString()))
        val given = canonical.optJSONArray("sheets") ?: return listOf(withChart(computed(table(canonical)), canonical))
        return (0 until given.length()).map { index ->
            val sheet = given.getJSONObject(index)
            withChart(computed(table(sheet)).copy(name = sheet.getString("name")), sheet)
        }
    }

    private fun withChart(table: DocumentTable, given: JSONObject): DocumentTable =
        given.optJSONObject("chart")?.let { table.copy(chart = SheetChart.of(it, table)) } ?: table

    private fun computed(table: DocumentTable): DocumentTable {
        val all = SheetFormula.computed(table.allRows)
        return table.copy(rows = if (table.header.isEmpty()) all else all.drop(1))
    }

    /** Excel allows 31 characters, no [ ] : * ? / \ and no two sheets with one name. */
    private fun unique(asked: String, index: Int, taken: MutableSet<String>): String {
        val spare = "Sheet${index + 1}"
        val clean = asked.replace(FORBIDDEN, " ").trim().trim('\'').take(MAX_NAME).trim().ifEmpty { spare }
        val name = if (clean.lowercase() !in taken) clean else spare
        require(taken.add(name.lowercase())) { "اسم ورقة مكرّر" }
        return name
    }
}
