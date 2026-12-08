package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.TextDocuments.xml
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Use the smallest interoperable packages and keep spreadsheet strings literal. */
internal object OoxmlDocuments {
    private const val TYPES = "http://schemas.openxmlformats.org/package/2006/content-types"
    private const val RELS = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val OFFICE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val WORD = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val SHEET = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"

    val wordParts = mapOf("[Content_Types].xml" to "Types", "_rels/.rels" to "Relationships", "word/document.xml" to "document")
    val sheetParts = mapOf("[Content_Types].xml" to "Types", "_rels/.rels" to "Relationships",
        "xl/workbook.xml" to "workbook", "xl/_rels/workbook.xml.rels" to "Relationships", "xl/worksheets/sheet1.xml" to "worksheet")

    /** Canonical XML for our own authored packages, shared by writer and read-back check. */
    internal fun authoredParts(request: DocumentRequest): Map<String, String> {
        val parts = when (request.format) {
            DocumentFormat.DOCX -> wordParts(request)
            DocumentFormat.XLSX -> sheetParts(request.table!!)
            else -> error("Not an Office format")
        }
        return parts.mapValues { (_, body) -> "<?xml version=\"1.0\" encoding=\"UTF-8\"?>$body" }
    }

    fun write(request: DocumentRequest, file: File) {
        val parts = authoredParts(request)
        ZipOutputStream(file.outputStream().buffered()).use { output ->
            parts.forEach { (name, body) ->
                output.putNextEntry(ZipEntry(name))
                output.write(body.toByteArray(Charsets.UTF_8))
                output.closeEntry()
            }
        }
    }

    private fun wordParts(request: DocumentRequest) = mapOf(
        "[Content_Types].xml" to types(
            "/word/document.xml" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"
        ),
        "_rels/.rels" to relationships("officeDocument", "word/document.xml"),
        "word/document.xml" to buildString {
            append("<w:document xmlns:w=\"$WORD\"><w:body>")
            append(paragraph(request.title, 40))
            request.blocks.forEach { block ->
                when (block) {
                    is DocumentBlock.Heading -> append(paragraph(block.text, 34 - (block.level - 1) * 2))
                    is DocumentBlock.Paragraph -> append(paragraph(block.text))
                    is DocumentBlock.Bullets -> block.items.forEach { append(paragraph(it, prefix = "• ")) }
                    is DocumentBlock.Table -> append(wordTable(block.data))
                }
            }
            append("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>")
            append("<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" ")
            append("w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>")
        }
    )

    private fun paragraph(text: String, size: Int? = null, prefix: String = "") = buildString {
        val rtl = containsArabic(text)
        append("<w:p>")
        if (rtl) append("<w:pPr><w:bidi/><w:jc w:val=\"right\"/></w:pPr>")
        append("<w:r>")
        if (size != null || rtl) {
            append("<w:rPr>")
            if (size != null) append("<w:b/><w:bCs/><w:sz w:val=\"$size\"/><w:szCs w:val=\"$size\"/>")
            if (rtl) append("<w:rtl/>")
            append("</w:rPr>")
        }
        append((prefix + text).split(Regex("\r\n|\r|\n")).joinToString("<w:br/>") {
            "<w:t xml:space=\"preserve\">${xml(it)}</w:t>"
        })
        append("</w:r></w:p>")
    }

    private fun wordTable(table: DocumentTable) = buildString {
        val width = 9000 / table.allRows.first().size
        append("<w:tbl><w:tblPr><w:tblW w:w=\"9000\" w:type=\"dxa\"/></w:tblPr><w:tblGrid>")
        repeat(table.allRows.first().size) { append("<w:gridCol w:w=\"$width\"/>") }
        append("</w:tblGrid>")
        table.allRows.forEachIndexed { index, row ->
            append("<w:tr>")
            if (index == 0 && table.header.isNotEmpty()) append("<w:trPr><w:tblHeader/></w:trPr>")
            row.forEach { append("<w:tc>${paragraph(it.toString())}</w:tc>") }
            append("</w:tr>")
        }
        append("</w:tbl>")
    }

    private fun sheetParts(table: DocumentTable) = mapOf(
        "[Content_Types].xml" to types(
            "/xl/workbook.xml" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml",
            "/xl/worksheets/sheet1.xml" to "application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"
        ),
        "_rels/.rels" to relationships("officeDocument", "xl/workbook.xml"),
        "xl/workbook.xml" to "<workbook xmlns=\"$SHEET\" xmlns:r=\"$OFFICE\"><bookViews><workbookView/></bookViews><sheets>" +
            "<sheet name=\"Sheet1\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>",
        "xl/_rels/workbook.xml.rels" to relationships("worksheet", "worksheets/sheet1.xml"),
        "xl/worksheets/sheet1.xml" to worksheet(table)
    )

    private fun worksheet(table: DocumentTable) = buildString {
        append("<worksheet xmlns=\"$SHEET\">")
        if (table.allRows.any { row -> row.any { it is String && containsArabic(it) } }) {
            append("<sheetViews><sheetView workbookViewId=\"0\" rightToLeft=\"1\"/></sheetViews>")
        }
        append("<sheetData>")
        table.allRows.forEachIndexed { index, row ->
            val number = index + 1
            append("<row r=\"$number\">")
            row.forEachIndexed { column, value ->
                val ref = columnName(column) + number
                append(when (value) {
                    is Boolean -> "<c r=\"$ref\" t=\"b\"><v>${if (value) 1 else 0}</v></c>"
                    is Number -> "<c r=\"$ref\"><v>$value</v></c>"
                    else -> "<c r=\"$ref\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${xml(value.toString())}</t></is></c>"
                })
            }
            append("</row>")
        }
        append("</sheetData></worksheet>")
    }

    private fun columnName(index: Int): String {
        var value = index + 1
        val name = StringBuilder()
        while (value > 0) {
            value--
            name.append('A' + value % 26)
            value /= 26
        }
        return name.reverse().toString()
    }

    private fun types(vararg entries: Pair<String, String>) = buildString {
        append("<Types xmlns=\"$TYPES\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
        append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        entries.forEach { (part, type) -> append("<Override PartName=\"$part\" ContentType=\"$type\"/>") }
        append("</Types>")
    }

    private fun relationships(type: String, target: String) =
        "<Relationships xmlns=\"$RELS\"><Relationship Id=\"rId1\" Type=\"$OFFICE/$type\" Target=\"$target\"/></Relationships>"

    private fun containsArabic(text: String) = text.any { Character.getDirectionality(it) == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC }
}
