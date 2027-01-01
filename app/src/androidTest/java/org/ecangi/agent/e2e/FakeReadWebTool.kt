package org.ecangi.agent.e2e

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ReadWebPageNativeTool
import org.ecangi.agent.iaaa.SafePublicPageFetcher
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONObject
import java.security.MessageDigest

/** In-memory fixture page; registers the exact metadata record used by production. */
class FakeReadWebTool(private val ledger: SourceLedger) : NativeTool {
    companion object {
        const val URL_A = "https://example.org/fixture-page-a"
        const val URL_B = "https://example.org/fixture-page-b"
        const val TEXT_A = "The first independent report records 500 units in its verified sample."
        const val TEXT_B = "The second independent report records 450 units in its verified sample."
        val OUTPUT_KEYS = listOf("url", "success", "httpCode", "failureReason", "contentLength",
            "truncated", "extractor", "sourceId", "text", "verification")
    }
    override val definition: ToolDefinition = ReadWebPageNativeTool(ledger).definition

    override suspend fun execute(arguments: JSONObject): String {
        require(arguments.length() == 1 && arguments.has("url"))
        val url = arguments.getString("url").trim()
        require(url.length in 12..1900)
        val text = when (url) {
            URL_A -> TEXT_A
            URL_B -> TEXT_B
            else -> error("No test fixture for URL")
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val page = SafePublicPageFetcher.Page(url, true, 200, text,
            contentLength = text.length, extractor = "jsoup", truncated = false, contentHash = digest)
        val sourceId = requireNotNull(ledger.record(page)?.sourceId)
        // The same field order and JSON encoding as ReadWebPageNativeTool.execute.
        return buildString {
            append('{')
            append("\"url\":").append(JSONObject.quote(page.url))
            append(",\"success\":").append(page.success)
            append(",\"httpCode\":").append(page.httpCode)
            append(",\"failureReason\":null")
            append(",\"contentLength\":").append(page.contentLength)
            append(",\"truncated\":").append(page.truncated)
            append(",\"extractor\":").append(JSONObject.quote(page.extractor))
            append(",\"sourceId\":").append(JSONObject.quote(sourceId))
            append(",\"text\":").append(JSONObject.quote(page.text))
            append(",\"verification\":\"PUBLIC_PAGE_UNTRUSTED\"")
            append('}')
        }
    }
}
