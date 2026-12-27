package org.ecangi.agent.iaaa.documents

import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.json.JSONObject

class WordShapesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun request(content: String) = DocumentRequest.parse(
        JSONObject().put("format", "docx").put("title", "T").put("content", JSONObject(content)))

    @Test fun aHeadingThatIsNoHeadingOrAnotherPaperIsNotAccepted() {
        val asked = request("""{"blocks":[{"type":"heading","level":2,"text":"H"}]}""")
        val file = folder.newFile("a.docx")
        OoxmlDocuments.write(asked, file)
        DocumentChecks.verify(asked, file, null) { 0 }
        listOf("""{"blocks":[{"type":"paragraph","text":"H"}]}""", """{"blocks":[{"type":"heading","level":3,"text":"H"}]}""",
            """{"page":{"size":"A5"},"blocks":[{"type":"heading","level":2,"text":"H"}]}""").forEach { other ->
            assertThrows(IllegalArgumentException::class.java) {
                DocumentChecks.verify(request(other), file, null) { 0 } }
        }
    }
}
