package org.ecangi.agent.iaaa.documents

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException

/** Fault injection at the last validation-to-publication boundary, using synthetic local files only. */
class C6DocumentPublicationTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun writer() = DocumentFiles(tmp.root, { _, _, _ -> error("Not PDF") }, { error("Not PDF") })
    private fun request() = DocumentRequest.parse(JSONObject().put("format", "md")
        .put("title", "Synthetic inventory")
        .put("content", JSONObject().put("blocks", JSONArray().put(JSONObject()
            .put("type", "paragraph").put("text", "Stock quantity: 17")))))

    private fun staging(): File? = File(tmp.root, "created").listFiles().orEmpty()
        .singleOrNull { it.name.startsWith(".pending-") && it.length() > 0 }

    @Test fun sameLengthCorruptionAfterValidationCannotBePublished() {
        val files = writer()
        val request = request()
        val first = files.create(request)
        val existing = File(tmp.root, first.file)
        val original = existing.readBytes()
        var injected = false
        assertThrows(IllegalArgumentException::class.java) {
            files.create(request) {
                val staged = staging()
                if (!injected && staged != null) {
                    val before = staged.readText()
                    assertEquals(TextDocuments.content(request), before)
                    val wrong = before.replace("Stock quantity: 17", "Stock quantity: 71")
                    assertNotEquals(before, wrong)
                    assertEquals(before.toByteArray().size, wrong.toByteArray().size)
                    staged.writeText(wrong)
                    injected = true
                }
            }
        }
        assertTrue("The fault must be injected after writing", injected)
        assertArrayEquals(original, existing.readBytes())
        assertEquals(listOf(existing.name), existing.parentFile!!.listFiles().orEmpty().map { it.name })
    }

    @Test fun cancellationBeforePublicationKeepsExistingFileAndRemovesScratch() {
        val files = writer()
        val first = files.create(request())
        val existing = File(tmp.root, first.file)
        val original = existing.readBytes()
        var cancelled = false
        assertThrows(CancellationException::class.java) {
            files.create(request()) {
                if (staging() != null) {
                    cancelled = true
                    throw CancellationException("Synthetic cancellation before publication")
                }
            }
        }
        assertTrue(cancelled)
        assertArrayEquals(original, existing.readBytes())
        assertEquals(listOf(existing.name), existing.parentFile!!.listFiles().orEmpty().map { it.name })
    }

    @Test fun correctPublicationPreservesExistingAndMatchesFinalBytes() {
        val files = writer()
        val first = files.create(request())
        val second = files.create(request())
        assertNotEquals(first.file, second.file)
        val actual = File(tmp.root, second.file)
        assertEquals(second.bytes, actual.length())
        assertArrayEquals(File(tmp.root, first.file).readBytes(), actual.readBytes())
        assertEquals(TextDocuments.content(request()), actual.readText())
        assertEquals(2, actual.parentFile!!.listFiles().orEmpty().size)
    }
}
