package org.ecangi.agent.iaaa.documents

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class SlideContentVerifierTest {
    @get:Rule val folder = TemporaryFolder()

    private fun request(word: String) = DocumentRequest.parse(JSONObject()
        .put("format", "pptx").put("title", "خطة 2026").put("content", JSONObject("""{"blocks":[
            {"type":"heading","text":"الهدف"},{"type":"bullets","items":["$word","Second"]},
            {"type":"table","header":["شهر","Sales"],"rows":[["1",500],["2",650.5]]}]}""")))

    private fun written(request: DocumentRequest) = folder.newFile().also { OoxmlDocuments.write(request, it) }

    private fun changed(file: File, part: String, edit: (String) -> String?): File = folder.newFile().also { copy ->
        ZipFile(file).use { zip -> ZipOutputStream(copy.outputStream()).use { out ->
            zip.entries().asSequence().forEach { entry ->
                val body = zip.getInputStream(entry).readBytes().toString(Charsets.UTF_8)
                val kept = if (entry.name == part) edit(body) else body
                kept?.let { out.putNextEntry(ZipEntry(entry.name)); out.write(it.toByteArray()); out.closeEntry() }
            }
        } }
    }

    @Test fun aSavedPresentationIsReadBackSlideBySlide() {
        val request = request("أول")
        assertEquals(listOf("Office ZIP opened", "PowerPoint: 3 slides independently verified"),
            SlideContentVerifier.verify(request, written(request)))
    }

    @Test fun anyDifferenceIsFound() {
        val request = request("أول")
        val file = written(request)
        val slide = "ppt/slides/slide2.xml"
        listOf(changed(file, slide) { it.replace("Second", "Secnod") }, 
            changed(file, slide) { it.replaceFirst("<a:buChar char='•'/>", "") },
            changed(file, "ppt/slides/slide3.xml") { it.replace("650.5", "650.6") }, changed(file, slide) { null },
            changed(file, "ppt/theme/theme1.xml") { null },
            changed(file, "ppt/presentation.xml") { it.replace("r:id='rId3'", "r:id='rId4'") },
            written(request("ثان"))).forEach { bad ->
            assertThrows(IllegalArgumentException::class.java) { SlideContentVerifier.verify(request, bad) }
        }
    }
}
