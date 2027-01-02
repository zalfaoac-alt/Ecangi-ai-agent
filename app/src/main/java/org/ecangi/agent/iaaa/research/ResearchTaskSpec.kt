package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import java.util.UUID

private const val MAX_QUESTION_LENGTH = 4000
private const val MAX_PROJECT_LENGTH = 256
internal const val MAX_SUBJECT_LENGTH = 500
private const val MAX_REPORT_LENGTH = 1_000_000

/** His words stay whole and first; what they point to follows, so a short follow-up is not researched as it stands. */
internal fun researchRequest(question: String, subject: String): String =
    if (subject.isBlank()) question else "$question\n(Earlier in this conversation this refers to: $subject)"

/** The subject named by the model for a follow-up; empty when absent, too long or holding a secret. */
internal fun researchSubject(arguments: org.json.JSONObject): String =
    (arguments.opt("subject") as? String)?.trim().orEmpty()
        .takeIf { it.length <= MAX_SUBJECT_LENGTH && !SecretFilter.isSecret(it) }.orEmpty()

/** Explicit, public-research request only. No recalled memory, attachments or provider credentials. */
data class ResearchTaskSpec(val turnId: String, val question: String, val project: String?,
    internal val policyToken: String,
                            /**
                             * What his words refer to, when they point to something said earlier in the
                             * conversation.
                             */
                            val subject: String = "") {
    /** What the research is about: his own words, and what they refer to. */
    val request: String get() = researchRequest(question, subject)

    init {
        require(runCatching { UUID.fromString(turnId).toString() == turnId }.getOrDefault(false))
        require(question.isNotBlank() && question.length <= MAX_QUESTION_LENGTH && !SecretFilter.isSecret(question))
        require(subject.length <= MAX_SUBJECT_LENGTH && !SecretFilter.isSecret(subject))
        require(project == null || project.length <= MAX_PROJECT_LENGTH)
        require(policyToken.matches(Regex("[0-9a-f]{64}")))
    }
    override fun toString() = "ResearchTaskSpec(turnId=$turnId)"
    companion object { const val JOURNAL_VERSION = "research-replay-v4" }
}

data class ResearchTaskReport(val answer: String, val verification: String?, val assessedComplete: Boolean) {
    init { require(answer.isNotBlank() && answer.length <= MAX_REPORT_LENGTH) }
}
data class ResearchScheduleReceipt(val taskId: String, val scheduled: Boolean)

/** Strict optional extension of the old task JSON; manual tasks have neither field. */
internal object ResearchTaskCodec {
    fun encode(spec: ResearchTaskSpec) = org.json.JSONObject().put("turnId", spec.turnId)
        .put("question", spec.question).put("project", spec.project ?: org.json.JSONObject.NULL)
        .put("policyToken", spec.policyToken).put("subject", spec.subject)

    fun decode(row: org.json.JSONObject) = ResearchTaskSpec(text(row, "turnId"), text(row, "question"),
        if (row.isNull("project")) null else text(row, "project"), text(row, "policyToken"),
        if (row.has("subject")) text(row, "subject") else "")

    fun encode(report: ResearchTaskReport) = org.json.JSONObject().put("answer", report.answer)
        .put("verification", report.verification ?: org.json.JSONObject.NULL).put(
            "assessedComplete", report.assessedComplete)

    fun report(row: org.json.JSONObject) = ResearchTaskReport(text(row, "answer"),
        if (row.isNull("verification")) null else text(row, "verification"),
        row.get("assessedComplete") as? Boolean ?: error("invalid research outcome"))

    private fun text(row: org.json.JSONObject, key: String) =
        row.get(key) as? String ?: error("invalid research text")
}
