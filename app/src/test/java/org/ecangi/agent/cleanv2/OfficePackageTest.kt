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
    private val types = "[Content_Types].xml" to "<Types xmlns=\"t\"/>"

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

    private val main = mapOf("docx" to ("word/document.xml" to "<w:document xmlns:w=\"w\"><w:body/></w:document>"),
        "xlsx" to ("xl/workbook.xml" to "<workbook/>"), "pptx" to ("ppt/presentation.xml" to "<p:presentation xmlns:p=\"p\"/>"))

    @Test fun eachKindIsRecognisedByWhatIsInside() {
        main.forEach { (kind, part) ->
            val file = pack(types, part)
            assertTrue(kind, OfficePackage.whole(file) && OfficePackage.holds(file, kind))
            (OfficePackage.KINDS - kind).forEach { assertFalse("$kind is not $it", OfficePackage.holds(file, it)) }
        }
        assertTrue(OfficePackage.holds(pack(types, "word/document2.xml" to main.getValue("docx").second), "docx"))
    }

    /** ATT-19, 21: a package that only looks like an Office file is refused, for all three kinds. */
    @Test fun aHollowOrWrongPackageIsRefused() {
        main.forEach { (kind, part) ->
            assertFalse("$kind without its list of parts", OfficePackage.holds(pack(part), kind))
            assertFalse("$kind with rubbish", OfficePackage.holds(pack(types, part.first to "not xml"), kind))
            assertFalse("$kind cut inside", OfficePackage.holds(pack(types, part.first to part.second.dropLast(4)), kind))
            assertFalse("$kind of another element", OfficePackage.holds(pack(types, part.first to "<html/>"), kind))
            assertFalse("$kind with a neighbour's name",
                OfficePackage.holds(pack(types, part.first.replace(".xml", "-old.xml") to part.second), kind))
        }
    }

    @Test fun oneChangedByteInsideIsNoticed() {
        val file = pack(types, "a.txt" to "hello inside", method = ZipEntry.STORED)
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
        assertEquals("a", OfficePackage.rootOf(trap.byteInputStream()))
        assertNull(OfficePackage.rootOf("".byteInputStream()))
    }
}
