package org.ecangi.agent.cleanv2

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.util.zip.CRC32
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory

/** ATT-19, ATT-21: whether a zip arrived whole, and whether an Office file is really the kind its name says. */
internal object OfficePackage {
    /** For each kind: the element its main part consists of, that element's language, and the main part's declared type. */
    private class Main(val element: String, language: String) {
        val spaces = setOf("http://schemas.openxmlformats.org/${language}ml/2006/main", "http://purl.oclc.org/ooxml/${language}ml/main")
        val type = Regex("application/vnd\\.openxmlformats-officedocument\\.${language}ml\\.(document|sheet|presentation|slideshow|template)\\.main\\+xml")
    }
    private val MAIN = mapOf("docx" to Main("document", "wordprocessing"), "xlsx" to Main("workbook", "spreadsheet"),
        "pptx" to Main("presentation", "presentation"))
    val KINDS: Set<String> get() = MAIN.keys
    private const val TYPES_SPACE = "http://schemas.openxmlformats.org/package/2006/content-types"
    private const val TYPES = "[Content_Types].xml"
    /** Beyond this the contents are left to the reader, which has limits of its own against files that swell. */
    private const val CHECKED = 200L * 1024 * 1024
    private const val BUFFER = 16 * 1024

    /** Every file inside has the bytes it was packed with. */
    fun whole(file: File): Boolean = opened(file) { zip ->
        var read = 0L
        zip.entries().asSequence().filterNot { it.isDirectory }.all { entry ->
            if (read >= CHECKED) return@all true
            val sum = CRC32()
            val before = read
            zip.getInputStream(entry).use { from ->
                val buffer = ByteArray(BUFFER)
                generateSequence { from.read(buffer).takeIf { it >= 0 && read < CHECKED } }
                    .forEach { read += it; sum.update(buffer, 0, it) }
            }
            read >= CHECKED || entry.crc < 0 || (sum.value == entry.crc && read - before == entry.size)
        }
    }

    /**
     * The package's own list of parts names a main part of this [kind]; that part is there, is well-formed, and really is
     * such a document. (Word online calls its main part document2.xml, so the name comes from the list.)
     */
    fun holds(file: File, kind: String): Boolean = opened(file) { zip ->
        val main = MAIN.getValue(kind)
        val parts = zip.getEntry(TYPES)?.let { zip.getInputStream(it).use(::typesOf) }.orEmpty()
        val entry = parts.filterValues { main.type.matches(it) }.keys.firstNotNullOfOrNull { zip.getEntry(it.removePrefix("/")) }
        val root = entry?.let { zip.getInputStream(it).use(::rootOf) }
        root != null && root.name == main.element && root.space in main.spaces
    }

    private fun opened(file: File, check: (ZipFile) -> Boolean): Boolean =
        try { ZipFile(file).use(check) } catch (_: IOException) { false }

    internal data class Root(val space: String, val name: String)

    /** The outermost element of a well-formed XML text, or null. Nothing outside the text is ever opened. */
    internal fun rootOf(from: InputStream): Root? {
        var root: Root? = null
        val whole = read(from) { at, _ -> if (root == null) root = at }
        return root.takeIf { whole }
    }

    /** Part name to declared type, or null when it is not a package's list of parts. */
    private fun typesOf(from: InputStream): Map<String, String>? {
        var root: Root? = null
        val parts = LinkedHashMap<String, String>()
        val whole = read(from) { at, attributes ->
            if (root == null) root = at
            if (at == Root(TYPES_SPACE, "Override")) parts[attributes.getValue("PartName").orEmpty()] = attributes.getValue("ContentType").orEmpty()
        }
        return parts.takeIf { whole && root == Root(TYPES_SPACE, "Types") }
    }

    /** False when the text is not well-formed. */
    private fun read(from: InputStream, onElement: (Root, Attributes) -> Unit): Boolean {
        val reader = object : DefaultHandler() {
            override fun startElement(uri: String?, local: String?, name: String, attributes: Attributes) =
                onElement(Root(uri.orEmpty(), name.substringAfterLast(':')), attributes)
            override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))
        }
        return try {
            SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().parse(from, reader)
            true
        } catch (_: SAXException) { false }
    }
}
