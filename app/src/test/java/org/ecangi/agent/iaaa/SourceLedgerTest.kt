package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress

class SourceLedgerTest {
    @get:Rule val temporary = TemporaryFolder()
    private val url = "https://example.org/article"
    private val seconds = 1_700_000_000L
    private fun ledger() = SourceLedger(temporary.root) { seconds }

    private fun reader(ledger: SourceLedger, body: String, code: Int = 200): ReadWebPageNativeTool {
        val client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("stub").header("Content-Type", "text/html")
                .body(body.toResponseBody()).build()
        }).build()
        val fetcher = SafePublicPageFetcher(client) {
            listOf(InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8)))
        }
        return ReadWebPageNativeTool(ledger, fetcher)
    }

    private suspend fun read(ledger: SourceLedger, text: String, code: Int = 200): JSONObject =
        JSONObject(reader(ledger, "<article><p>$text</p></article>", code)
            .execute(JSONObject().put("url", url)))

    @Test fun successfulReadPersistsOnlyMetadataAndReturnsSourceId() = runBlocking {
        val response = read(ledger(), "abc")
        assertTrue(response.getBoolean("success"))
        val entry = ledger().list().single()
        assertEquals(entry.sourceId, response.getString("sourceId"))
        assertFalse(entry.sourceId.isBlank())
        assertEquals(url, entry.url)
        assertEquals(seconds, entry.fetchedAt)
        assertEquals(200, entry.httpCode)
        assertEquals(3, entry.contentLength)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", entry.contentHash)
        val file = File(temporary.root, "source_ledger.json")
        val persisted = JSONArray(file.readText()).getJSONObject(0)
        assertEquals(setOf("sourceId", "url", "fetchedAt", "httpCode", "contentHash", "contentLength"),
            persisted.keys().asSequence().toSet())
        assertFalse(persisted.has("text"))
        assertEquals(listOf("source_ledger.json"), temporary.root.listFiles()!!.map { it.name })
    }

    @Test fun failedReadDoesNotCreateOrModifyLedger() = runBlocking {
        val failed = read(ledger(), "failure", 404)
        assertFalse(failed.getBoolean("success"))
        assertTrue(failed.has("sourceId") && failed.isNull("sourceId"))
        assertEquals("http_404", failed.getString("failureReason"))
        assertTrue(ledger().list().isEmpty())
        assertFalse(File(temporary.root, "source_ledger.json").exists())
        read(ledger(), "existing")
        val file = File(temporary.root, "source_ledger.json")
        val original = file.readText()
        read(ledger(), "another failure", 503)
        assertEquals(original, file.readText())
        assertEquals(1, ledger().list().size)
    }

    @Test fun sameFullTextKeepsHashButDifferentUnshownTailChangesIt() = runBlocking {
        val existing = ledger()
        val prefix = "x".repeat(SafePublicPageFetcher.MAX_CHARS)
        val a = read(existing, prefix + "A")
        val b = read(existing, prefix + "A")
        val c = read(existing, prefix + "B")
        assertEquals(a.getString("text"), c.getString("text"))
        assertTrue(a.getBoolean("truncated"))
        assertEquals(SafePublicPageFetcher.MAX_CHARS + 1, a.getInt("contentLength"))
        val records = ledger().list()
        assertEquals(2, records.size)
        assertEquals(a.getString("sourceId"), b.getString("sourceId"))
        assertNotEquals(a.getString("sourceId"), c.getString("sourceId"))
        assertNotEquals(records[0].contentHash, records[1].contentHash)
        assertEquals(SafePublicPageFetcher.MAX_CHARS + 1, records[0].contentLength)
    }

    @Test fun sameUrlAndContentReuseSourceIdAfterReload() = runBlocking {
        val first = read(ledger(), "Repeated article body.").getString("sourceId")
        val again = read(ledger(), "Repeated article body.").getString("sourceId")
        assertEquals(first, again)
        assertEquals(first, ledger().list().single().sourceId)
        assertEquals(1, JSONArray(File(temporary.root, "source_ledger.json").readText()).length())
    }

    @Test fun sameHashOnDifferentUrlCreatesDifferentSourceId() = runBlocking {
        val first = read(ledger(), "Identical article.").getString("sourceId")
        val entry = ledger().list().single()
        val different = SafePublicPageFetcher.Page(
            url = "https://other.example.org/article", success = true,
            httpCode = 200, text = "Identical article.",
            contentLength = entry.contentLength, contentHash = entry.contentHash
        )
        val second = requireNotNull(ledger().record(different)).sourceId
        assertNotEquals(first, second)
        assertEquals(2, ledger().list().size)
    }

    @Test fun deletionRemovesOnlyTheRequestedRecordPersistently() = runBlocking {
        val first = read(ledger(), "first").getString("sourceId")
        val second = read(ledger(), "second").getString("sourceId")
        assertTrue(ledger().delete(first))
        assertEquals(listOf(second), ledger().list().map { it.sourceId })
        assertFalse(ledger().delete(first))
        assertTrue(ledger().delete(second))
        assertTrue(ledger().list().isEmpty())
        assertEquals(0, JSONArray(File(temporary.root, "source_ledger.json").readText()).length())
    }
}
