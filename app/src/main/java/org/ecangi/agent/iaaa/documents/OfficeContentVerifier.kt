package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.tools.formats.OfficeFormatAdapter
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.StringReader
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/** Independent namespace-aware reader for Eagle's limited authored Office profile, not arbitrary imports. */
internal object OfficeContentVerifier {
    private const val WORD = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val SHEET = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val TYPES = "http://schemas.openxmlformats.org/package/2006/content-types"
    private const val RELS = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val OFFICE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val XML = "http://www.w3.org/XML/1998/namespace"
    private const val XMLNS = "http://www.w3.org/2000/xmlns/"

    private data class Shape(
        val ns: String, val name: String,
        val attrs: Map<Pair<String, String>, String> = emptyMap(),
        val children: List<Shape> = emptyList(),
        val text: String? = null, val numeric: Boolean = false
    )

    fun verify(request: DocumentRequest, file: File): List<String> {
        val expected = if (request.format == DocumentFormat.DOCX) word(request) else spreadsheet(requireNotNull(request.table))
        ZipFile(file).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            require(names.size == expected.size && names.toSet() == expected.keys) { "أجزاء Office لا تطابق الطلب" }
            val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            parser.setEntityResolver { _, _ -> throw SAXException("External XML references are not allowed") }
            parser.setErrorHandler(object : DefaultHandler() {
                override fun error(e: SAXParseException) { throw e }
                override fun fatalError(e: SAXParseException) { throw e }
            })
            var remaining = OfficeFormatAdapter.TOTAL_LIMIT
            for ((path, shape) in expected) {
                val entry = requireNotNull(zip.getEntry(path))
                require(entry.size in 1..OfficeFormatAdapter.PART_LIMIT) { "حجم جزء Office غير صالح: $path" }
                val bytes = zip.getInputStream(entry).use { OfficeFormatAdapter.readCapped(it, minOf(remaining, OfficeFormatAdapter.PART_LIMIT)) }
                require(bytes.size.toLong() == entry.size) { "حجم جزء Office غير صالح: $path" }
                remaining -= bytes.size
                val xml = DocumentContentVerifier.utf8(bytes)
                require("<!DOCTYPE" !in xml) { "جزء Office يحتوي تعريفًا خارجيًا" }
                val document = parser.parse(InputSource(StringReader(xml)))
                val root = document.documentElement
                for (i in 0 until document.childNodes.length) {
                    require(document.childNodes.item(i) === root) { "جزء Office يحتوي عناصر غير متوقعة: $path" }
                }
                compare(root, shape, path)
            }
        }
        return listOf("Office ZIP opened", "Office: " + expected.size + " XML parts independently verified")
    }

    private fun compare(actual: Element, expected: Shape, path: String) {
        fun check(ok: Boolean) = require(ok) { "محتوى Office لا يطابق الطلب: $path/" + expected.name }
        check(actual.namespaceURI.orEmpty() == expected.ns && actual.localName == expected.name)
        val attributes = mutableMapOf<Pair<String, String>, String>()
        for (i in 0 until actual.attributes.length) {
            val a = actual.attributes.item(i)
            if (a.namespaceURI != XMLNS) attributes[a.namespaceURI.orEmpty() to (a.localName ?: a.nodeName)] = a.nodeValue
        }
        check(attributes == expected.attrs)
        val children = ArrayList<Element>()
        val text = StringBuilder()
        for (i in 0 until actual.childNodes.length) {
            val n = actual.childNodes.item(i)
            when (n.nodeType) {
                Node.ELEMENT_NODE -> children.add(n as Element)
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> text.append(n.nodeValue)
                else -> check(false)
            }
        }
        if (expected.text == null) check(text.all { it in " \t\r\n" })
        else if (expected.numeric) {
            val n = text.toString().toBigDecimalOrNull()
            val e = expected.text.toBigDecimalOrNull()
            check(n != null && e != null && n.compareTo(e) == 0)
        } else check(text.toString() == expected.text)
        check(children.size == expected.children.size)
        for (i in children.indices) compare(children[i], expected.children[i], path)
    }

    private fun attrs(ns: String, values: Map<String, String>) = values.mapKeys { ns to it.key }
    private fun w(name: String, vararg children: Shape, a: Map<String, String> = emptyMap(), text: String? = null, preserve: Boolean = false) =
        Shape(WORD, name, attrs(WORD, a) + (if (preserve) mapOf((XML to "space") to "preserve") else emptyMap()), children.toList(), text)
    private fun x(name: String, vararg children: Shape, a: Map<String, String> = emptyMap(), text: String? = null, numeric: Boolean = false, preserve: Boolean = false) =
        Shape(SHEET, name, attrs("", a) + (if (preserve) mapOf((XML to "space") to "preserve") else emptyMap()), children.toList(), text, numeric)
    private fun plain(ns: String, name: String, vararg children: Shape, a: Map<String, String> = emptyMap()) =
        Shape(ns, name, attrs("", a), children.toList())

    private fun contentTypes(vararg overrides: Pair<String, String>) = plain(TYPES, "Types",
        plain(TYPES, "Default", a = mapOf("Extension" to "rels", "ContentType" to "application/vnd.openxmlformats-package.relationships+xml")),
        plain(TYPES, "Default", a = mapOf("Extension" to "xml", "ContentType" to "application/xml")),
        *overrides.map { (part, type) -> plain(TYPES, "Override", a = mapOf("PartName" to part, "ContentType" to type)) }.toTypedArray())
    private fun relationship(type: String, target: String) = plain(RELS, "Relationships",
        plain(RELS, "Relationship", a = mapOf("Id" to "rId1", "Type" to "$OFFICE/$type", "Target" to target)))

    private fun arabic(text: String) = text.any { Character.getDirectionality(it) == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC }

    private fun paragraph(value: String, size: Int? = null, bullet: Boolean = false): Shape {
        val rtl = arabic(value)
        val properties = ArrayList<Shape>()
        if (size != null) {
            properties += w("b"); properties += w("bCs")
            properties += w("sz", a = mapOf("val" to size.toString()))
            properties += w("szCs", a = mapOf("val" to size.toString()))
        }
        if (rtl) properties += w("rtl")
        val run = ArrayList<Shape>()
        if (properties.isNotEmpty()) run += w("rPr", *properties.toTypedArray())
        val lines = (if (bullet) "• $value" else value).replace("\r\n", "\n").replace('\r', '\n').split('\n')
        lines.forEachIndexed { i, line ->
            if (i != 0) run += w("br")
            run += w("t", text = line, preserve = true)
        }
        val body = ArrayList<Shape>()
        if (rtl) body += w("pPr", w("bidi"), w("jc", a = mapOf("val" to "right")))
        body += w("r", *run.toTypedArray())
        return w("p", *body.toTypedArray())
    }

    private fun wordTable(table: DocumentTable): Shape {
        val count = table.allRows.first().size
        val width = 9000 / count
        val rows = table.allRows.mapIndexed { i, row ->
            val cells = row.map { w("tc", paragraph(it.toString())) }
            val header = if (i == 0 && table.header.isNotEmpty()) listOf(w("trPr", w("tblHeader"))) else emptyList()
            w("tr", *(header + cells).toTypedArray())
        }
        return w("tbl", w("tblPr", w("tblW", a = mapOf("w" to "9000", "type" to "dxa"))),
            w("tblGrid", *List(count) { w("gridCol", a = mapOf("w" to width.toString())) }.toTypedArray()), *rows.toTypedArray())
    }

    private fun word(request: DocumentRequest): Map<String, Shape> {
        val blocks = ArrayList<Shape>()
        blocks += paragraph(request.title, 40)
        request.blocks.forEach { block ->
            when (block) {
                is DocumentBlock.Heading -> blocks += paragraph(block.text, 36 - block.level * 2)
                is DocumentBlock.Paragraph -> blocks += paragraph(block.text)
                is DocumentBlock.Bullets -> block.items.forEach { blocks += paragraph(it, bullet = true) }
                is DocumentBlock.Table -> blocks += wordTable(block.data)
            }
        }
        blocks += w("sectPr", w("pgSz", a = mapOf("w" to "11906", "h" to "16838")),
            w("pgMar", a = mapOf("top" to "1440", "right" to "1440", "bottom" to "1440", "left" to "1440",
                "header" to "720", "footer" to "720", "gutter" to "0")))
        return mapOf(
            "[Content_Types].xml" to contentTypes("/word/document.xml" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"),
            "_rels/.rels" to relationship("officeDocument", "word/document.xml"),
            "word/document.xml" to w("document", w("body", *blocks.toTypedArray()))
        )
    }

    private fun column(index: Int): String {
        var n = index
        val reversed = StringBuilder()
        do { reversed.append('A' + n % 26); n = n / 26 - 1 } while (n >= 0)
        return reversed.reverse().toString()
    }

    private fun spreadsheet(table: DocumentTable): Map<String, Shape> {
        val rows = table.allRows.mapIndexed { i, row ->
            val rowNumber = i + 1
            val cells = row.mapIndexed { j, value ->
                val address = column(j) + rowNumber
                when (value) {
                    is Boolean -> x("c", x("v", text = if (value) "1" else "0"), a = mapOf("r" to address, "t" to "b"))
                    is Number -> x("c", x("v", text = value.toString(), numeric = true), a = mapOf("r" to address))
                    else -> x("c", x("is", x("t", text = value.toString(), preserve = true)), a = mapOf("r" to address, "t" to "inlineStr"))
                }
            }
            x("row", *cells.toTypedArray(), a = mapOf("r" to rowNumber.toString()))
        }
        val data = x("sheetData", *rows.toTypedArray())
        val views = if (table.allRows.any { row -> row.any { it is String && arabic(it) } })
            listOf(x("sheetViews", x("sheetView", a = mapOf("workbookViewId" to "0", "rightToLeft" to "1")))) else emptyList()
        val sheet = Shape(SHEET, "sheet", attrs("", mapOf("name" to "Sheet1", "sheetId" to "1")) + ((OFFICE to "id") to "rId1"))
        return mapOf(
            "[Content_Types].xml" to contentTypes(
                "/xl/workbook.xml" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml",
                "/xl/worksheets/sheet1.xml" to "application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"),
            "_rels/.rels" to relationship("officeDocument", "xl/workbook.xml"),
            "xl/workbook.xml" to x("workbook", x("bookViews", x("workbookView")), x("sheets", sheet)),
            "xl/_rels/workbook.xml.rels" to relationship("worksheet", "worksheets/sheet1.xml"),
            "xl/worksheets/sheet1.xml" to x("worksheet", *(views + data).toTypedArray())
        )
    }
}
