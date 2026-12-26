package org.ecangi.agent.cleanv2

import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory

/** ATT-19, ATT-21: whether a zip arrived whole, and whether an Office file is really the kind its name says. */
internal object OfficePackage {
    /** For each kind: how its main part is called (Word online writes document2.xml) and the element it consists of. */
    private val MAIN = mapOf("docx" to (Regex("word/document\\d*\\.xml") to "document"),
        "xlsx" to (Regex("xl/workbook\\d*\\.xml") to "workbook"),
        "pptx" to (Regex("ppt/presentation\\d*\\.xml") to "presentation"))
    val KINDS: Set<String> get() = MAIN.keys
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

    /** The list of its parts and its main part are there, and both are well-formed documents of the right kind. */
    fun holds(file: File, kind: String): Boolean = opened(file) { zip ->
        val (name, element) = MAIN.getValue(kind)
        val main = zip.entries().asSequence().firstOrNull { name.matches(it.name) }
        main != null && root(zip, main) == element && zip.getEntry(TYPES)?.let { root(zip, it) } == "Types"
    }

    private fun opened(file: File, check: (ZipFile) -> Boolean): Boolean =
        try { ZipFile(file).use(check) } catch (_: IOException) { false }

    private fun root(zip: ZipFile, entry: ZipEntry): String? = zip.getInputStream(entry).use(::rootOf)

    /** The outermost element of a well-formed XML text without its prefix, or null. Nothing outside it is ever opened. */
    internal fun rootOf(from: InputStream): String? {
        var root: String? = null
        val reader = object : DefaultHandler() {
            override fun startElement(uri: String?, local: String?, name: String, attributes: org.xml.sax.Attributes?) {
                if (root == null) root = name.substringAfterLast(':')
            }
            override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))
        }
        return try {
            SAXParserFactory.newInstance().newSAXParser().parse(from, reader)
            root
        } catch (_: SAXException) { null }
    }
}
