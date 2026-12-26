package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.speaking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class DocumentChangesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val files by lazy { DocumentFiles(tmp.root, { file, _, _ -> file.writeText("%PDF"); 1 }, { 1 }) }
    private val changes by lazy { DocumentChanges(files) }
    private val nothing = {}

    private fun create(status: String = "final") = changes.create(DocumentRequest.parse(JSONObject("""{"format":"docx",
        "title":"Offer","status":"$status","content":{"blocks":[{"type":"paragraph","text":"Price 100"},
        {"type":"paragraph","text":"Thanks"}]}}""")), nothing)

    @Test fun aChangeIsANewVersionThatRemembersTheOneBefore() {
        assertEquals("created/Offer.docx", create().file)
        val opened = changes.open("Offer.docx")
        assertEquals(2, opened.getJSONArray("parts").length())
        val first = files.find("Offer.docx")!!.readBytes()
        val edited = changes.edit(JSONObject("""{"file":"Offer.docx","edits":[
            {"op":"replace_text","find":"100","with":"90"}]}"""),
            nothing)
        assertEquals("Offer-2.docx", edited.getString("filename"))
        assertEquals("Offer.docx", edited.getString("previous"))
        assertEquals(2, edited.getInt("version"))
        assertEquals(1, edited.getInt("unchanged_parts"))
        assertTrue(edited.getBoolean("content_verified"))
        assertArrayEquals(first, files.find("Offer.docx")!!.readBytes())
        assertEquals(2, changes.open("").getJSONArray("documents").length())
        assertTrue("90" in changes.open("Offer-2.docx").toString())
    }

    @Test fun aDraftSaysSoUntilItIsFinal() = speaking("en") {
        assertEquals("created/Offer - draft.docx", create("draft").file)
        val final = changes.edit(JSONObject("""{"file":"Offer - draft.docx","status":"final"}"""), nothing)
        assertEquals("Offer.docx", final.getString("filename"))
        assertFalse(final.getBoolean("draft"))
    }

    @Test fun hisTemplateKeepsEverythingElse() {
        val logo = ByteArray(300) { it.toByte() }
        val template = File(tmp.root, "template.docx")
        ZipOutputStream(template.outputStream()).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
            }
            put("word/media/logo.png", logo)
            put("word/styles.xml", "<styles/>".toByteArray())
            put("word/document.xml", ("<w:document xmlns:w=\"w\"><w:p><w:r><w:t>Na</w:t></w:r>" +
                "<w:r><w:t>me: ___</w:t></w:r>" +
                "</w:p></w:document>").toByteArray())
        }
        val before = template.readBytes()
        assertEquals("Name: ___", changes.open("template.docx").getJSONArray("words").getString(0))
        val edited = changes.edit(JSONObject("""{"file":"template.docx","edits":[
            {"op":"replace_text","find":"Name: ___","with":"Name: ريتا"}]}"""), nothing)
        assertTrue(edited.getBoolean("content_verified"))
        assertArrayEquals(before, template.readBytes())
        ZipFile(files.find("created/template-edit.docx")!!).use { zip ->
            assertArrayEquals(logo, zip.getInputStream(zip.getEntry("word/media/logo.png")).readBytes())
            assertTrue("ريتا" in String(zip.getInputStream(zip.getEntry("word/document.xml")).readBytes()))
        }
    }

    @Test fun whatCannotBeChangedIsSaidAndNothingIsWritten() {
        File(tmp.root, "scan.pdf").writeText("%PDF")
        File(tmp.root, "locked.docx").writeText("not a zip")
        File(tmp.root, "data.json").writeText("{\"a\":1}")
        fun refused(json: String) = assertThrows(IllegalArgumentException::class.java) {
            changes.edit(JSONObject(json), nothing)
        }
        val edit = """"edits":[{"op":"replace_text","find":"a","with":"b"}]"""
        refused("""{"file":"scan.pdf",$edit}""")
        refused("""{"file":"locked.docx",$edit}""")
        refused("""{"file":"missing.docx",$edit}""")
        refused("""{"file":"../data.json",$edit}""")
        refused("""{"file":"data.json"}""")
        assertEquals(0, changes.open("").getJSONArray("documents").length())
        val changed = changes.edit(JSONObject("""{"file":"data.json",$edit}"""), nothing)
        assertEquals("data-edit.json", changed.getString("filename"))
        assertEquals("{\"b\":1}", files.find("created/data-edit.json")!!.readText())
        assertEquals("his own file is still the one he names", "{\"a\":1}", files.find("data.json")!!.readText())
        val again = changes.edit(JSONObject("""{"file":"data-edit.json","edits":[{"op":"replace_text","find":"b","with":"c"}]}"""), nothing)
        assertEquals("data-edit-2.json", again.getString("filename"))
    }
}
