package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.HttpStatus
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.WebPdf
import org.json.JSONObject
import java.util.Locale

/** Completion describes observed work, never the correctness of a conclusion. */
object DeepResearchGate {
    enum class Status { COMPLETE, PARTIAL, INSUFFICIENT_EVIDENCE }
    /**
     * The plan as it ended: how many parts it had, his own ones that are not fully answered, and those for which
     * something was found but nobody could judge whether that is the whole answer.
     */
    data class Coverage(val parts: Int, val short: List<String>, val unsure: List<String> = emptyList())
    data class Evidence(val distinctPages: Int, val counterExecuted: Boolean) {
        /** The language of the question, for the notice only. */
        var lang: String = "ar"
        /** Separate from the procedural page/search observation status. */
        internal var goalAssessment: ResearchGoalAssessment.Result? = null
        /** What the work set out to answer; null when no plan was carried out, and then nothing proves completion. */
        internal var plan: Coverage? = null
        /** Sites of which only a part could be read, although something was taken from them. */
        internal var partlyRead: List<String> = emptyList()
        /**
         * Complete = every part of the plan is answered from pages that were read. No count of pages stands for that.
         */
        val status: Status get() = when {
            distinctPages == 0 -> Status.INSUFFICIENT_EVIDENCE
            plan?.let { it.parts > 0 && it.short.isEmpty() && it.unsure.isEmpty() } == true -> Status.COMPLETE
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
        if (!record.success || !record.transportSuccess) null else
            org.ecangi.agent.iaaa.StrictJson.objectOrNull(record.output)

    /**
     * What of a page was not read: its end, or the pages of a file that hold only pictures. Empty when all of it was.
     */
    internal fun unread(page: JSONObject): String = listOfNotNull(
        "its end, because it is too long".takeIf { page.optBoolean("truncated") },
        WebPdf.scanned(page.optString("text"))?.let { "pages without readable words: $it" }).joinToString("; ")

    internal fun page(record: ToolExecutionRecord): JSONObject? {
        if (record.name != "read_web_page") return null
        return receipt(record)?.takeIf { r ->
            val code = r.opt("httpCode")
            val source = r.opt("sourceId") as? String
            r.opt("success") == true && r.isNull("error") &&
                HttpStatus.optionalSuccess(code) &&
                !source.isNullOrBlank() && source != "null" &&
                (r.opt("text") as? String)?.isNotBlank() == true && urlKey(r.optString("url")) != null
        }
    }

    fun assess(records: List<ToolExecutionRecord>): Evidence {
        // URL aliases and identical bodies connect the same evidence component, independent of observation order.
        // A page that changed body and a mirror of either version are conservatively one component.
        val parent = HashMap<String, String>()
        fun root(key: String): String {
            parent.putIfAbsent(key, key)
            var node = key
            while (parent.getValue(node) != node) node = parent.getValue(node)
            var next = key
            while (next != node) { val old = parent.getValue(next); parent[next] = node; next = old }
            return node
        }
        for (page in records.mapNotNull(::page)) {
            val url = root("url:" + checkNotNull(urlKey(page.getString("url"))))
            val body = root("body:" + whitespace.replace(page.getString("text").trim(), " "))
            if (url != body) parent[body] = url
        }
        val distinct = parent.keys.map { root(it) }.toSet().size
        val counter = records.any { r ->
            r.name == "web_search" && r.purpose == "counter" &&
                receipt(r)?.let { it.isNull("error") && (!it.has("ok") || it.opt("ok") == true) &&
                    (!it.has("success") || it.opt("success") == true) && it.optJSONArray("results") != null } == true
        }
        return Evidence(distinct, counter)
    }

    fun notice(evidence: Evidence): String = listOf(
        if (evidence.status == Status.COMPLETE) "" else
            DeepResearchText.notice(evidence.distinctPages, evidence.plan, evidence.lang),
        DeepResearchText.partlyRead(evidence.partlyRead, evidence.lang),
        evidence.goalAssessment?.let { DeepResearchText.goalNotice(it, evidence.lang) }.orEmpty()
    ).filter { it.isNotBlank() }.joinToString("\n")
}
