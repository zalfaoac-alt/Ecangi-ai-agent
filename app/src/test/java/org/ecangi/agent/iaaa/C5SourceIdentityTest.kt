package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.ecangi.agent.iaaa.research.ExaPages
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress

/** C5 Batch 2, AUD-03: declared metadata is labelled as such; retrieval time is distinct from first record; Exa too. */
class C5SourceIdentityTest {
    @get:Rule val temporary = TemporaryFolder()
    private val url = "https://example.org/decree"
    private val html = """<html lang="fr"><head><title>Décret</title><meta property="article:published_time" content="2015-06-01">
        </head><body><article><p>Le décret fixe l'amende à 500 000 livres.</p><time datetime="2024-02-02">commentaire</time>
        </article></body></html>"""

    private fun tool(ledgerClock: () -> Long, now: () -> Long): ReadWebPageNativeTool {
        val client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .header("Content-Type", "text/html").body(html.toResponseBody()).build()
        }).build()
        return ReadWebPageNativeTool(SourceLedger(temporary.root, epochSeconds = ledgerClock),
            SafePublicPageFetcher(client) { listOf(InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))) }, now)
    }

    @Test fun aRepeatedReadKeepsTheFirstRecordAndReportsTheNewRetrieval() = runBlocking {
        val first = JSONObject(tool({ 100L }, { 100L }).execute(JSONObject().put("url", url)))
        val again = JSONObject(tool({ 900L }, { 900L }).execute(JSONObject().put("url", url)))
        assertEquals(first.getString("sourceId"), again.getString("sourceId"))
        assertEquals(100L, again.getLong("firstRecordedAt"))
        assertEquals(900L, again.getLong("retrievedAt"))
    }

    @Test fun declaredMetadataIsLabelledAndATimeElementIsNotThePublicationDate() = runBlocking {
        val out = JSONObject(tool({ 1L }, { 1L }).execute(JSONObject().put("url", url)))
        val declared = out.getJSONObject("declared")
        assertEquals("2015-06-01", declared.getString("published"))
        assertEquals("2024-02-02", declared.getString("timeElement"))
        assertTrue(out.getString("declaredNote").contains("not independently verified"))
        assertFalse(out.has("page"))
    }

    @Test fun exaResultsCarryTheProvidersDatesAsDeclared() {
        val raw = JSONObject().put("results", JSONArray().put(JSONObject().put("url", "https://example.org/a")
            .put("title", "A").put("publishedDate", "2025-03-01").put("author", "Desk").put("text",
                "x".repeat(250)))).toString()
        val hit = ExaPages.parse(raw).single()
        assertEquals("2025-03-01", hit.published)
        val out = JSONObject(ExaPages({ "k" }, SourceLedger(temporary.root)).record(hit)!!)
        assertEquals("2025-03-01", out.getJSONObject("declared").getString("published"))
        assertTrue(out.getString("declaredNote").contains("search provider"))
        val bare = ExaPages.parse(JSONObject().put("results",
            JSONArray().put(JSONObject().put("url", "https://example.org/b")
            .put("text", "y".repeat(250)))).toString()).single()
        assertNull(JSONObject(ExaPages({ "k" }, SourceLedger(temporary.root)).record(bare)!!).optJSONObject("declared"))
    }
}
