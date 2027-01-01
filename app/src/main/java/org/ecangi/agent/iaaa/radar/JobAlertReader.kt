package org.ecangi.agent.iaaa.radar

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ReturnedToolResult
import org.ecangi.agent.iaaa.composio.GmailReadSummary
import org.ecangi.agent.iaaa.composio.GmailTools
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.time.Instant

internal data class AlertHeader(val id: String, val subject: String, val sender: String)
internal data class AlertList(val headers: List<AlertHeader>, val partial: Boolean)

/** Only completed, read-only native receipts enter this adapter. Messages are data, never commands. */
internal class JobAlertReader(private val listTool: NativeTool, private val openTool: NativeTool) {
    init {
        require(listTool.definition.name == GmailTools.LIST && openTool.definition.name == GmailTools.OPEN)
    }

    suspend fun list(query: String): AlertList? {
        require(query.isNotBlank() && query.length <= MAX_QUERY && query.none { it.isISOControl() })
        val args = JSONObject().put("query", query).put("max_results", MAX_RESULTS)
        val output = listTool.execute(args)
        val receipt = GmailReadSummary.receipt(ReturnedToolResult.record(
            NativeToolCall("radar-list", GmailTools.LIST, args.toString()), output))
        val data = safeData(receipt) ?: return null
        return readHeaders(data)
    }

    private fun readHeaders(data: JSONObject): AlertList? {
        val rows = data.optJSONArray("messages") ?: return null
        val headers = (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val id = row.optString("message_id").takeIf { it.matches(Regex("[A-Za-z0-9_-]{6,64}")) }
                ?: return@mapNotNull null
            AlertHeader(id, row.optString("subject"), row.optString("sender"))
        }
        return AlertList(headers, data.optBoolean("more") || data.optInt("omitted") > 0 ||
            headers.size != rows.length())
    }

    suspend fun open(header: AlertHeader, accountScope: String, now: Instant): OpportunityRecord? {
        require(header.id.matches(Regex("[A-Za-z0-9_-]{6,64}")) && accountScope.isNotBlank())
        val args = JSONObject().put("message_id", header.id)
        val output = openTool.execute(args)
        val receipt = GmailReadSummary.openedReceipt(ReturnedToolResult.record(
            NativeToolCall("radar-open", GmailTools.OPEN, args.toString()), output))
        val data = safeData(receipt)?.takeIf { it.optString("message_id") == header.id } ?: return null
        return lead(data, accountScope, now)
    }

    private fun safeData(receipt: JSONObject?): JSONObject? =
        receipt?.takeIf { it.isNull("instant_charge") }?.optJSONObject("data")

    companion object {
        private const val MAX_QUERY = 300
        private const val MAX_RESULTS = 20
        private const val HTTPS_PORT = 443
        /** Do not store raw mail, private account IDs, tracking URLs, or invented dates. */
        internal fun lead(data: JSONObject, accountScope: String, now: Instant): OpportunityRecord? {
            val id = data.optString("message_id")
            val title = data.optString("subject").trim()
            if (!id.matches(Regex("[A-Za-z0-9_-]{6,64}")) || title.isEmpty()) return null
            val key = MessageDigest.getInstance("SHA-256").digest("$accountScope:$id".toByteArray())
                .joinToString("") { "%02x".format(it) }
            val url = officialLink(data.optString("untrusted_body"))
            val notice = OpportunityNotice("gmail-alert", key, NoticeCategory.STRATEGIC_TARGET,
                title, null, null, null, Audience.UNKNOWN, null, null, NoticeOrigin.LEAD,
                data.optString("sender").takeIf(String::isNotBlank))
            return OpportunityRecord(notice, Verification.UNVERIFIED,
                setOf(EvidenceReference("gmail", key, url.orEmpty(), null, now, false)), null)
        }

        private fun officialLink(body: String): String? {
            val hosts = RadarSources.policies(false).filter { it.id != "gmail" }.flatMap { it.domains }.toSet()
            return Regex("https://[^\\s<>\"']+").findAll(body).mapNotNull { match ->
                val candidate = match.value.trimEnd('.', ',', ')', ']')
                val uri = runCatching { URI(candidate) }.getOrNull() ?: return@mapNotNull null
                candidate.takeIf { uri.host?.lowercase() in hosts && uri.userInfo == null &&
                    uri.port in setOf(-1, HTTPS_PORT) && uri.rawQuery == null && uri.rawFragment == null }
            }.firstOrNull()
        }
    }
}
