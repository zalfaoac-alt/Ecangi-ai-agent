package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OfficePackageTest {
    @get:Rule val folder = TemporaryFolder()
    private val base = "application/vnd.openxmlformats-officedocument"
    private fun types(part: String, type: String, space: String =
        "http://schemas.openxmlformats.org/package/2006/content-types") =
        "[Content_Types].xml" to "<Types xmlns=\"$space\"><Override PartName=\"/$part\" ContentType=\"$type\"/></Types>"

    private fun pack(vararg parts: Pair<String, String>, method: Int = ZipEntry.DEFLATED): File =
        folder.newFile().also { file ->
            ZipOutputStream(file.outputStream()).use { zip ->
                parts.forEach { (name, words) ->
                    val body = words.toByteArray()
                    zip.putNextEntry(ZipEntry(name).also {
                        it.method = method; it.size = body.size.toLong()
                        it.crc = java.util.zip.CRC32().apply { update(body) }.value
                    })
                    zip.write(body); zip.closeEntry()
                }
            }
        }

    private class Kind(val part: String, val type: String, val body: String)
    private val main = mapOf(
        "docx" to Kind("word/document.xml", "$base.wordprocessingml.document.main+xml",
            "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body/></w:document>"),
        "xlsx" to Kind("xl/workbook.xml", "$base.spreadsheetml.sheet.main+xml",
            "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"/>"),
        "pptx" to Kind("ppt/presentation.xml", "$base.presentationml.presentation.main+xml",
            "<p:presentation xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"/>"))

    @Test fun eachKindIsRecognisedByWhatIsInside() {
        main.forEach { (kind, m) ->
            val file = pack(types(m.part, m.type), m.part to m.body)
            assertTrue(kind, OfficePackage.whole(file) && OfficePackage.holds(file, kind))
            (OfficePackage.KINDS - kind).forEach { assertFalse("$kind is not $it", OfficePackage.holds(file, it)) }
        }
        val word = main.getValue("docx")
        assertTrue("Word online", OfficePackage.holds(
            pack(types("word/document2.xml", word.type), "word/document2.xml" to word.body), "docx"))
        val strict = word.body.replace("http://schemas.openxmlformats.org/wordprocessingml/2006/main",
            "http://purl.oclc.org/ooxml/wordprocessingml/main")
        assertTrue("strict", OfficePackage.holds(pack(types(word.part, word.type), word.part to strict), "docx"))
    }

    /** ATT-19, 21: a package that only looks like an Office file is refused, for all three kinds. */
    @Test fun aHollowOrWrongPackageIsRefused() {
        main.forEach { (kind, m) ->
            val good = types(m.part, m.type)
            val wrong = mapOf(
                "without its list of parts" to pack(m.part to m.body),
                "with a list of another language" to pack(types(m.part, m.type, "urn:not-office"), m.part to m.body),
                "whose list names no main part" to pack(types(m.part, "application/xml"), m.part to m.body),
                "whose main part is missing" to pack(good, "other.xml" to m.body),
                "with rubbish" to pack(good, m.part to "not xml"),
                "cut inside" to pack(good, m.part to m.body.dropLast(4)),
                "of another element" to pack(good, m.part to "<html/>"),
                "of another language" to pack(good, m.part to m.body.replace(Regex("http[^\"]*"), "urn:not-word")))
            wrong.forEach { (why, file) -> assertFalse("$kind $why", OfficePackage.holds(file, kind)) }
        }
    }

    /** What Eagle itself makes must pass its own check. */
    @Test fun eaglesOwnListOfPartsIsAccepted() {
        main.forEach { (kind, m) ->
            val list = "[Content_Types].xml" to org.ecangi.agent.iaaa.documents.OoxmlDocuments.types(
                listOf("/${m.part}" to m.type))
            assertTrue(kind, OfficePackage.holds(pack(list, m.part to m.body), kind))
        }
    }

    @Test fun oneChangedByteInsideIsNoticed() {
        val file = pack("b.txt" to "x", "a.txt" to "hello inside", method = ZipEntry.STORED)
        assertTrue(OfficePackage.whole(file))
        val bytes = file.readBytes()
        val at = String(bytes, Charsets.ISO_8859_1).indexOf("hello")
        bytes[at] = 'j'.code.toByte()
        file.writeBytes(bytes)
        assertFalse(OfficePackage.whole(file))
    }

    @Test fun nothingOutsideTheTextIsEverOpened() {
        val secret = folder.newFile().apply { writeText("secret") }
        val trap = "<!DOCTYPE a [<!ENTITY x SYSTEM \"${secret.toURI()}\">]><a>&x;</a>"
        assertEquals(OfficePackage.Root("", "a"), OfficePackage.rootOf(trap.byteInputStream()))
        assertNull(OfficePackage.rootOf("".byteInputStream()))
    }
}
