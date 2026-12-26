package org.ecangi.agent.iaaa.research

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

/** Completion describes observed work, never the correctness of a conclusion. */
object DeepResearchGate {
    private const val PAGES = 4

    enum class Status { COMPLETE, PARTIAL, INSUFFICIENT_EVIDENCE }
    data class Evidence(val distinctPages: Int, val counterExecuted: Boolean) {
        /** The language of the question, for the notice only. */
        var lang: String = "ar"
        val status: Status get() = when {
            distinctPages >= PAGES && counterExecuted -> Status.COMPLETE
            distinctPages < 3 -> Status.INSUFFICIENT_EVIDENCE
            else -> Status.PARTIAL
        }
    }

    private val tracking = setOf("fbclid", "gclid", "dclid", "msclkid", "mc_cid", "mc_eid", "igshid", "_hsenc", "_hsmi")
    private val whitespace = Regex("[\\s\\p{Z}]+")

    internal fun urlKey(raw: String): String? {
        val url = raw.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() } ?: return null
        return url.newBuilder().fragment(null).query(null).apply {
            val kept = (0 until url.querySize).filter { i ->
                val name = url.queryParameterName(i).lowercase(Locale.ROOT)
                !name.startsWith("utm_") && name !in tracking
            }.sortedBy { url.queryParameterName(it) }
            kept.forEach { addQueryParameter(url.queryParameterName(it), url.queryParameterValue(it)) }
        }.build().toString()
    }

    internal fun receipt(record: ToolExecutionRecord): JSONObject? =
        if (!record.success || !record.transportSuccess) null else try { JSONObject(record.output) }
        catch (_: JSONException) { null }

    internal fun page(record: ToolExecutionRecord): JSONObject? {
        if (record.name != "read_web_page") return null
        return receipt(record)?.takeIf { r ->
            val code = r.opt("httpCode")
            val source = r.opt("sourceId") as? String
            r.opt("success") == true && r.isNull("error") &&
                (code == null || code is Number && code.toInt() in 200..299) &&
                !source.isNullOrBlank() && source != "null" &&
                (r.opt("text") as? String)?.isNotBlank() == true && urlKey(r.optString("url")) != null
        }
    }

    fun assess(records: List<ToolExecutionRecord>): Evidence {
        val urls = HashSet<String>()
        val content = HashSet<String>()
        var distinct = 0
        for (page in records.mapNotNull(::page)) {
            val newUrl = urls.add(checkNotNull(urlKey(page.getString("url"))))
            val newBody = content.add(whitespace.replace(page.getString("text").trim(), " "))
            if (newUrl && newBody) distinct++
        }
        val counter = records.any { r ->
            r.name == "web_search" && r.purpose == "counter" &&
                receipt(r)?.let { it.isNull("error") && it.optJSONArray("results") != null } == true
        }
        return Evidence(distinct, counter)
    }

    fun notice(evidence: Evidence): String = if (evidence.status == Status.COMPLETE) "" else
        DeepResearchText.notice(evidence.distinctPages, PAGES, evidence.counterExecuted, evidence.lang)
}
