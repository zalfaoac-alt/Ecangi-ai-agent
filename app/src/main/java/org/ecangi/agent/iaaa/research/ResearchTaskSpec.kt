package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import java.util.UUID

private const val MAX_QUESTION_LENGTH = 4000
private const val MAX_PROJECT_LENGTH = 256
private const val MAX_REPORT_LENGTH = 200_000

/** Explicit, public-research request only. No recalled memory, attachments or provider credentials. */
data class ResearchTaskSpec(val turnId: String, val question: String, val project: String?, internal val policyToken: String) {
    init {
        require(runCatching { UUID.fromString(turnId).toString() == turnId }.getOrDefault(false))
        require(question.isNotBlank() && question.length <= MAX_QUESTION_LENGTH && !SecretFilter.isSecret(question))
        require(project == null || project.length <= MAX_PROJECT_LENGTH)
        require(policyToken.matches(Regex("[0-9a-f]{64}")))
    }
    override fun toString() = "ResearchTaskSpec(turnId=$turnId)"
    companion object { const val JOURNAL_VERSION = "research-replay-v1" }
}

data class ResearchTaskReport(val answer: String, val verification: String?, val assessedComplete: Boolean) {
    init { require(answer.isNotBlank() && answer.length <= MAX_REPORT_LENGTH) }
}
data class ResearchScheduleReceipt(val taskId: String, val scheduled: Boolean)

/** Strict optional extension of the old task JSON; manual tasks have neither field. */
internal object ResearchTaskCodec {
    fun encode(spec: ResearchTaskSpec) = org.json.JSONObject().put("turnId", spec.turnId)
        .put("question", spec.question).put("project", spec.project ?: org.json.JSONObject.NULL)
        .put("policyToken", spec.policyToken)

    fun decode(row: org.json.JSONObject) = ResearchTaskSpec(text(row, "turnId"), text(row, "question"),
        if (row.isNull("project")) null else text(row, "project"), text(row, "policyToken"))

    fun encode(report: ResearchTaskReport) = org.json.JSONObject().put("answer", report.answer)
        .put("verification", report.verification ?: org.json.JSONObject.NULL).put("assessedComplete", report.assessedComplete)

    fun report(row: org.json.JSONObject) = ResearchTaskReport(text(row, "answer"),
        if (row.isNull("verification")) null else text(row, "verification"),
        row.get("assessedComplete") as? Boolean ?: error("invalid research outcome"))

    private fun text(row: org.json.JSONObject, key: String) =
        row.get(key) as? String ?: error("invalid research text")
}
