package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.cite.NumberDirection
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Use the smallest interoperable packages and keep spreadsheet strings literal. */
internal object OoxmlDocuments {
    private const val TYPES = "http://schemas.openxmlformats.org/package/2006/content-types"
    private const val RELS = "http://schemas.openxmlformats.org/package/2006/relationships"
    internal const val OFFICE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    val wordParts = mapOf("[Content_Types].xml" to "Types", "_rels/.rels" to "Relationships", "word/document.xml" to "document",
        "word/styles.xml" to "styles", "word/numbering.xml" to "numbering", "word/_rels/document.xml.rels" to "Relationships")
    val sheetParts = mapOf("[Content_Types].xml" to "Types", "_rels/.rels" to "Relationships",
        "xl/workbook.xml" to "workbook", "xl/_rels/workbook.xml.rels" to "Relationships", "xl/worksheets/sheet1.xml" to "worksheet")

    /** Canonical XML for our own authored packages, shared by writer and read-back check. */
    internal fun authoredParts(request: DocumentRequest): Map<String, String> {
        val parts = when (request.format) {
            DocumentFormat.DOCX -> WordParts.of(request)
            DocumentFormat.XLSX -> SheetParts.of(request.sheets, request.page)
            DocumentFormat.PPTX -> SlideParts.of(SlidePlan.of(request))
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

    internal fun types(entries: List<Pair<String, String>>) = buildString {
        append("<Types xmlns=\"$TYPES\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
        append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        entries.forEach { (part, type) -> append("<Override PartName=\"$part\" ContentType=\"$type\"/>") }
        append("</Types>")
    }

    internal fun relationships(entries: List<Pair<String, String>>) = buildString {
        append("<Relationships xmlns=\"$RELS\">")
        entries.forEachIndexed { index, (type, target) ->
            append("<Relationship Id=\"rId${index + 1}\" Type=\"$OFFICE/$type\" Target=\"$target\"/>")
        }
        append("</Relationships>")
    }

    /** Words ready for an Office file: escaped, and in an Arabic line "$75.20" keeps its order. */
    internal fun words(text: String) =
        TextDocuments.xml(if (containsArabic(text)) NumberDirection.inFile(text) else text)

    internal fun containsArabic(text: String) = text.any {
        Character.getDirectionality(it) == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
    }
}
