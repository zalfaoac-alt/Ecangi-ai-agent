package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.tools.formats.OfficeFormatAdapter
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import java.io.File
import java.io.StringReader
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Reads the saved presentation back without the writer's code: every slide is reached the way PowerPoint reaches it
 * (package, presentation, relationship, slide) and its words, bullets and cells must be the requested ones, in order.
 */
internal object SlideContentVerifier {
    private const val SLIDE_TYPE = "/relationships/slide"
    private const val MISMATCH = "محتوى العرض لا يطابق الطلب"

    fun verify(request: DocumentRequest, file: File): List<String> {
        val expected = SlidePlan.of(request)
        ZipFile(file).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            require(names.size == names.toSet().size) { MISMATCH }
            val documents = names.associateWith { read(zip, it) }
            val targets = links(documents, "", "/officeDocument").single()
            val slides = order(documents, targets)
            require(slides.size == expected.size) { MISMATCH }
            slides.zip(expected).forEach { (path, slide) ->
                compare(part(documents, path), slide)
                val charts = links(documents, path, "/chart").map { part(documents, it).documentElement }
                require(charts.size == listOfNotNull(slide.chart).size) { MISMATCH }
                charts.forEach { ChartVerifier.check(it, slide.chart!!) }
            }
            // No link of the package may lead nowhere.
            names.filter { it.endsWith(".rels") }.map { it.replace("_rels/", "").removeSuffix(".rels") }
                .forEach { from -> links(documents, from, "").forEach { part(documents, it) } }
            return listOf("Office ZIP opened", "PowerPoint: " + slides.size + " slides independently verified")
        }
    }

    private fun part(documents: Map<String, Document>, path: String) = requireNotNull(documents[path]) { MISMATCH }

    private fun read(zip: ZipFile, name: String): Document {
        val entry = zip.getEntry(name)
        require(entry.size in 1..OfficeFormatAdapter.PART_LIMIT) { "حجم جزء Office غير صالح: $name" }
        val bytes = zip.getInputStream(entry).use { OfficeFormatAdapter.readCapped(it, OfficeFormatAdapter.PART_LIMIT) }
        val xml = DocumentContentVerifier.utf8(bytes)
        require("<!DOCTYPE" !in xml) { "جزء Office يحتوي تعريفًا خارجيًا" }
        val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        parser.setEntityResolver { _, _ -> throw SAXException("External XML references are not allowed") }
        return parser.parse(InputSource(StringReader(xml)))
    }

    private fun elements(root: Element, name: String): List<Element> =
        root.getElementsByTagNameNS("*", name).let { found -> (0 until found.length).map { found.item(it) as Element } }

    private fun relationFile(part: String): String {
        val folder = part.substringBeforeLast('/', "")
        return (if (folder.isEmpty()) "" else "$folder/") + "_rels/" + part.substringAfterLast('/') + ".rels"
    }

    private fun resolve(part: String, target: String): String {
        val steps = ArrayDeque(part.substringBeforeLast('/', "").split('/').filter { it.isNotEmpty() })
        target.split('/').forEach { if (it == "..") steps.removeLast() else steps.addLast(it) }
        return steps.joinToString("/")
    }

    private fun links(documents: Map<String, Document>, part: String, type: String): List<String> =
        elements(part(documents, relationFile(part)).documentElement, "Relationship")
            .filter { it.getAttribute("Type").endsWith(type) }.map { resolve(part, it.getAttribute("Target")) }

    /** The slides in the order the presentation shows them, not the order they are stored in. */
    private fun order(documents: Map<String, Document>, presentation: String): List<String> {
        val byId = elements(part(documents, relationFile(presentation)).documentElement, "Relationship")
            .filter { it.getAttribute("Type").endsWith(SLIDE_TYPE) }
            .associate { it.getAttribute("Id") to resolve(presentation, it.getAttribute("Target")) }
        return elements(part(documents, presentation).documentElement, "sldId")
            .map { requireNotNull(byId[it.getAttributeNS(OoxmlDocuments.OFFICE, "id")]) { MISMATCH } }
    }

    private fun compare(document: Document, slide: Slide) {
        val shapes = elements(document.documentElement, "sp")
        val lines = shapes.flatMap { elements(it, "p") }.map { p -> words(p) to elements(p, "buChar").isNotEmpty() }
        require(lines == listOf(slide.title to false) + slide.lines.map { it.text.replace("\u200E", "") to it.bullet } +
            listOfNotNull(slide.chart?.source?.takeIf { it.isNotBlank() }?.let { it to false })) { MISMATCH }
        val cells = elements(document.documentElement, "tr").map { row -> elements(row, "tc").map { words(it) } }
        require(cells == slide.table?.allRows.orEmpty().map { row -> row.map { it.toString() } }) { MISMATCH }
    }

    private fun words(part: Element) = elements(part, "t").joinToString("") { it.textContent.replace("\u200E", "") }
}
