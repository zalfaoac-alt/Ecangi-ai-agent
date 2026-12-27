package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.components.ChartSpec
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal enum class DocumentFormat(val extension: String, val mime: String) {
    CSV("csv", "text/csv"),
    JSON("json", "application/json"),
    MD("md", "text/markdown"),
    HTML("html", "text/html"),
    DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    PPTX("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
    PDF("pdf", "application/pdf");

    companion object {
        fun from(extension: String) = entries.firstOrNull { it.extension == extension.lowercase(Locale.ROOT) }
    }
}

internal sealed interface DocumentBlock {
    data class Heading(val text: String, val level: Int) : DocumentBlock
    data class Paragraph(val text: String) : DocumentBlock
    data class Bullets(val items: List<String>) : DocumentBlock
    data class Table(val data: DocumentTable) : DocumentBlock
    data class Chart(val spec: ChartSpec) : DocumentBlock
}

internal data class DocumentTable(val header: List<Any>, val rows: List<List<Any>>, val name: String = "Sheet1",
                                  val chart: SheetChart? = null) {
    val allRows: List<List<Any>> get() = if (header.isEmpty()) rows else listOf(header) + rows
}

/** Validate the whole request before any file is reserved or written. */
internal data class DocumentRequest(
    val format: DocumentFormat,
    val title: String,
    val blocks: List<DocumentBlock>,
    val table: DocumentTable?,
    val content: JSONObject,
    /** Every sheet of a workbook; one for the other table formats. */
    val sheets: List<DocumentTable> = listOfNotNull(table),
    /** A draft says so in the name of its file; a final document has the plain name. */
    val draft: Boolean = false,
    val page: PageSetup = PageSetup()
) {
    companion object {
        fun parse(args: JSONObject): DocumentRequest =
            read(args).copy(draft = requestedStatus(args) == DocumentSource.DRAFT,
                page = PageSetup.of(args.getJSONObject("content")))

        internal fun requestedStatus(args: JSONObject): String? {
            if (!args.has("status")) return null
            val status = args.opt("status")
            require(status == DocumentSource.DRAFT || status == DocumentSource.FINAL) { "حالة المستند غير صالحة" }
            return status as String
        }

        private fun read(args: JSONObject): DocumentRequest {
            val format = requireNotNull(DocumentFormat.from(args.optString("format"))) { "صيغة المستند غير مدعومة" }
            val title = text(args.get("title")).trim()
            require(title.isNotBlank() && title.length <= 120) { "عنوان المستند مطلوب (حتى 120 حرفًا)" }
            val content = args.getJSONObject("content")
            require(content.toString().length <= 250_000) { "محتوى المستند كبير جدًا" }
            if (format == DocumentFormat.XLSX || format == DocumentFormat.CSV) {
                val sheets = if (format == DocumentFormat.CSV) listOf(table(content))
                    else SheetRequest.sheets(content) { table(it, formulas = true) }
                return DocumentRequest(format, title, emptyList(), sheets.first(), content, sheets)
            }
            val blocks = content.getJSONArray("blocks").items().map {
                require(it is JSONObject) { "قسم المستند ليس كائنًا" }
                block(it)
            }
            require(blocks.isNotEmpty()) { "محتوى المستند فارغ" }
            return DocumentRequest(format, title, blocks, null, content).also {
                if (format == DocumentFormat.PPTX) SlidePlan.of(it)   // refused before anything is written
            }
        }

        private fun block(input: JSONObject) = when (input.optString("type")) {
            "heading" -> {
                val level = if (!input.has("level")) 2 else
                    requireNotNull(input.opt("level") as? Int) { "مستوى العنوان يجب أن يكون عدداً صحيحاً" }
                require(level in 1..6) { "مستوى العنوان بين 1 و6" }
                DocumentBlock.Heading(text(input.get("text")), level)
            }
            "paragraph" -> DocumentBlock.Paragraph(text(input.get("text")))
            "bullets" -> DocumentBlock.Bullets(input.getJSONArray("items").items().map(::text))
            "table" -> DocumentBlock.Table(table(input))
            "chart" -> DocumentBlock.Chart(chart(input))
            else -> throw IllegalArgumentException("نوع قسم المستند غير مدعوم")
        }

        private fun chart(input: JSONObject): ChartSpec {
            val drawn = requireNotNull(ChartSpec.of(JSONObject(input.toString()).put("type", input.optString("kind", "bar")))) {
                "أرقام الرسم البياني لا تصلح لهذا النوع من الرسوم"
            }
            (listOf(drawn.title, drawn.unit, drawn.source) + drawn.labels + drawn.series.map { it.name }).forEach(::text)
            return drawn
        }

        private fun table(input: JSONObject, formulas: Boolean = false): DocumentTable {
            val header = if (input.has("header")) row(input.getJSONArray("header"), false) else emptyList()
            val rows = input.getJSONArray("rows").items().map {
                require(it is JSONArray) { "كل صف يجب أن يكون مصفوفة" }
                row(it, formulas)
            }
            val columns = header.takeIf { it.isNotEmpty() }?.size ?: rows.firstOrNull()?.size ?: 0
            require(columns in 1..256 && rows.size <= 10_000 && rows.all { it.size == columns }) {
                "صفوف الجدول يجب أن تحتوي على العدد نفسه من الأعمدة"
            }
            return DocumentTable(header, rows)
        }

        private fun row(array: JSONArray, formulas: Boolean): List<Any> = array.items().map {
            when (it) {
                is JSONObject -> {
                    require(formulas) { "المعادلات متاحة في ملفات Excel فقط" }
                    SheetFormula.of(text(it.get("formula")), it.optBoolean("percent"))
                }
                is String -> text(it)
                is Number, is Boolean -> it
                JSONObject.NULL -> ""
                else -> throw IllegalArgumentException("خلية الجدول يجب أن تكون نصًا أو رقمًا أو قيمة منطقية")
            }
        }

        private fun JSONArray.items() = (0 until length()).map { get(it) }

        private fun text(value: Any): String {
            require(value is String) { "قيمة نصّية مطلوبة" }
            require(value.codePoints().allMatch { it == 9 || it == 10 || it == 13 ||
                it in 0x20..0xD7FF || it in 0xE000..0xFFFD || it in 0x10000..0x10FFFF }) {
                "النص يحتوي على محارف غير مدعومة"
            }
            return value
        }
    }
}
