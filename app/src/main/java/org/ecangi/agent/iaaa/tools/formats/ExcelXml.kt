package org.ecangi.agent.iaaa.tools.formats

import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import org.xml.sax.ext.DefaultHandler2

/** Canonicalize spreadsheet tag/attribute names by URI, never by the spelling of the source prefix. */
internal object ExcelXml {
    private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val STRICT_MAIN = "http://purl.oclc.org/ooxml/spreadsheetml/main"
    private const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val STRICT_REL = "http://purl.oclc.org/ooxml/officeDocument/relationships"
    private const val PACKAGE = "http://schemas.openxmlformats.org/package/2006/relationships"

    fun canonical(xml: String, root: String): String {
        // All Excel inputs are decoded UTF-8 and capped by the ZIP adapter before SAX.
        // Reject declarations before parsing, including internal entity definitions.
        require("<!DOCTYPE" !in xml) { "Spreadsheet DTD is not supported" }
        val namespace = if (root == "Relationships") setOf("", PACKAGE) else setOf("", MAIN, STRICT_MAIN)
        val out = StringBuilder()
        var depth = 0
        var skipped = 0
        var rootNamespace = ""
        var sheetData = false
        fun append(value: String) {
            require(out.length + value.length <= 16 * 1024 * 1024) { "Spreadsheet XML expansion limit exceeded" }
            out.append(value)
        }
        val handler = object : DefaultHandler2() {
            override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                if (depth++ == 0) {
                    require(localName == root && uri in namespace) { "Unexpected spreadsheet XML root" }
                    rootNamespace = uri
                }
                if (skipped > 0 || uri != rootNamespace) { skipped++; return }
                if (root == "worksheet" && depth == 2 && localName == "sheetData") sheetData = true
                append("<$localName")
                for (i in 0 until attributes.length) {
                    val name = when (attributes.getURI(i)) {
                        "" -> attributes.getLocalName(i)
                        REL, STRICT_REL -> "r:" + attributes.getLocalName(i)
                        else -> continue
                    }
                    append(" $name=\"" + escape(attributes.getValue(i), attribute = true) + "\"")
                }
                append(">")
            }

            override fun endElement(uri: String, localName: String, qName: String) {
                depth--
                if (skipped > 0) { skipped--; return }
                append("</$localName>")
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (skipped == 0) append(escape(String(ch, start, length), attribute = false))
            }

            override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
                throw IllegalArgumentException("External spreadsheet entity is not supported")
            override fun error(e: SAXParseException) = throw e
            override fun fatalError(e: SAXParseException) = throw e
        }
        SAXParserFactory.newInstance().apply { isNamespaceAware = true }
            .newSAXParser().parse(InputSource(StringReader(xml)), handler)
        require(root != "worksheet" || sheetData) { "Spreadsheet worksheet data missing" }
        return out.toString()
    }

    private fun escape(s: String, attribute: Boolean) = buildString(s.length) {
        s.forEach {
            append(when (it) {
                '&' -> "&amp;"
                '<' -> "&lt;"
                '>' -> "&gt;"
                '"' -> if (attribute) "&quot;" else "\""
                else -> it.toString()
            })
        }
    }
}
