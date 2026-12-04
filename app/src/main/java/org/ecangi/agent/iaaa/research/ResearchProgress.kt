package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.AgentAnswer
import org.json.JSONArray
import org.json.JSONObject

/** Fixed durable frontier for deep research. No provider prompt, credentials, or whole conversation is stored. */
internal class ResearchProgress(private val disk: ResearchCheckpoint, private val binding: String, first: Work) {
    data class Work(val text: String, val goal: String?, val width: Int, val level: Int)
    companion object {
        const val MAX_MODEL = 24
        const val MAX_WEB = 36
        const val MAX_WORK = 36
        const val MAX_RECORDS = 64
        const val MAX_VISITED = MAX_WEB * 4
        const val MAX_FINDINGS = 60
        private const val MAX_REPORT_CHARS = 160_000
        internal fun isCompleted(row: JSONObject): Boolean {
            val done = row.optJSONObject("completed") ?: return false
            val text = done.opt("text") as? String ?: return false
            val rounds = done.opt("rounds") as? Int ?: return false
            return text.length in 1..MAX_REPORT_CHARS && rounds in 1..MAX_MODEL &&
                row.optJSONArray("remaining")?.length() == 0 && row.isNull("pages")
        }
        private fun JSONArray.objects(max: Int): List<JSONObject> {
            check(length() <= max)
            return List(length()) { getJSONObject(it) }
        }
    }

    private val old = disk.load(binding)
    private val created = old?.getLong("created") ?: disk.now()
    val queue = old?.getJSONArray("remaining")?.objects(MAX_WORK)
        ?.map { row -> Work(row.getString("text"), if (row.isNull("goal")) null else row.getString("goal"), row.getInt("width"), row.getInt("level")) }
        ?.toMutableList() ?: mutableListOf(first)
    var findings = old?.getJSONArray("findings")?.objects(MAX_FINDINGS)?.map {
        DeepResearchEngine.Learning(it.getString("text"), it.getString("id"), it.getString("url"), it.getString("quote"))
    } ?: emptyList()
    var records = old?.getJSONArray("records")?.objects(MAX_RECORDS)?.map {
        ToolExecutionRecord(it.getString("id"), it.getString("tool"), it.getBoolean("success"), it.getString("output"))
    } ?: emptyList()
    var visited = old?.getJSONArray("visited")?.let { a ->
        check(a.length() <= MAX_VISITED)
        List(a.length()) { a.getString(it) }.toSet()
    } ?: emptySet()
    var pages = old?.optJSONArray("pages")?.objects(MAX_WEB)?.map {
        DeepResearchEngine.Page(it.getString("id"), it.getString("url"), it.getString("text"))
    }
    var modelUsed = old?.getInt("modelUsed") ?: 0
        private set
    var webUsed = old?.getInt("webUsed") ?: 0
        private set

    private var completed: AgentAnswer? = old?.takeIf(::isCompleted)?.getJSONObject("completed")
        ?.let { AgentAnswer(it.getString("text"), records, it.getInt("rounds")) }

    fun completedReport(): AgentAnswer? = completed

    /** Seal the final answer and exact receipts before returning it to a caller. */
    fun finish(answer: AgentAnswer) {
        check(queue.isEmpty() && pages == null && answer.text.length in 1..MAX_REPORT_CHARS &&
            answer.modelRounds in 1..MAX_MODEL && answer.toolResults == records)
        completed = answer
        save()
    }

    init {
        check(modelUsed in 0..MAX_MODEL && webUsed in 0..MAX_WEB)
        check(old?.has("completed") != true || completed != null)
        check(queue.all { it.text.length <= 6000 && (it.goal?.length ?: 0) <= 500 && it.width in 1..4 && it.level in 1..3 })
    }

    class LimitReached : IllegalStateException("Research budget was exhausted.")

    /** Charge before the remote operation, including failed requests. Cancellation does not refund a debit. */
    fun debit(model: Boolean) {
        val age = disk.now() - created
        if (age !in 0..ResearchCheckpoint.MAX_AGE) throw LimitReached()
        if (model) {
            if (modelUsed >= MAX_MODEL) throw LimitReached()
            modelUsed++
        } else {
            if (webUsed >= MAX_WEB) throw LimitReached()
            webUsed++
        }
        save()
    }

    fun save() {
        check(queue.size <= MAX_WORK && records.size <= MAX_RECORDS && findings.size <= MAX_FINDINGS && visited.size <= MAX_VISITED)
        disk.save(binding, JSONObject().put("created", created).put("modelUsed", modelUsed).put("webUsed", webUsed)
            .put("completed", completed?.let { JSONObject().put("text", it.text).put("rounds", it.modelRounds) })
            .put("remaining", JSONArray(queue.map { JSONObject().put("text", it.text).put("goal", it.goal ?: JSONObject.NULL)
                .put("width", it.width).put("level", it.level) }))
            .put("findings", JSONArray(findings.map { JSONObject().put("text", it.text).put("id", it.sourceId)
                .put("url", it.url).put("quote", it.quote) }))
            .put("records", JSONArray(records.map { JSONObject().put("id", it.id).put("tool", it.name)
                .put("success", it.success).put("output", it.output) }))
            .put("pages", pages?.let { list -> JSONArray(list.map {
                JSONObject().put("id", it.sourceId).put("url", it.url).put("text", it.text) }) })
            .put("visited", JSONArray(visited.toList())))
    }
}
