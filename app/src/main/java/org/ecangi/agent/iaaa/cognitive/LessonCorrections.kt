package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject

/**
 * Phase 12 verification fix (owner order, Dec 21 2026; exam run 50761127708). The model states in its own envelope
 * whether his latest message gives a lasting instruction ("instruction": standing, this_request or none), in whatever
 * language he wrote. Two structural contradictions between that field and this turn's learn_lesson records are sent
 * back once each, as TurnCorrections does for other fields. No word list decides anything here.
 * - standing, but no learn_lesson call succeeded this turn: the lesson was not kept (L12D Arabic, L12E French).
 * - this_request or none, but a lesson was saved with basis stated: the model re-reads and fixes the wrong half (L12H).
 */
internal object LessonCorrections {
    const val MISSING = "lesson-missing"
    const val WRONG_BASIS = "lesson-basis"

    /** The model's own reading of his latest message, or null when the field is absent or unknown. */
    fun instruction(raw: String): String? {
        val body = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val value = runCatching { JSONObject(body).optString("instruction") }.getOrNull()?.trim()?.lowercase()
        return value?.takeIf { it in setOf("standing", "this_request", "none") }
    }

    private fun output(r: ToolExecutionRecord): JSONObject? =
        if (r.name == Lessons.NAME && r.success && r.transportSuccess)
            org.ecangi.agent.iaaa.StrictJson.objectOrNull(r.output) else null

    /** The next correction for this reply, or null; [sent] remembers which kinds were already sent this turn. */
    fun next(raw: String, observations: List<ToolExecutionRecord>, tools: Set<String>,
             sent: MutableSet<String>): String? {
        val said = if (Lessons.NAME in tools) instruction(raw) else null
        val results = observations.mapNotNull(::output)
        val acted = results.any { it.optString("status") in setOf("saved", "cancelled") }
        val statedKeys = results.filter { it.optString("status") == "saved" && it.optString("basis") == "stated" }
            .map { it.optString("key").removePrefix(Lessons.PREFIX).take(HANDLE) }
        val correction = when {
            said == null -> null
            said == "standing" && !acted && MISSING !in sent -> MISSING to MISSING_TEXT
            said != "standing" && statedKeys.isNotEmpty() && WRONG_BASIS !in sent ->
                WRONG_BASIS to wrongBasis(statedKeys)
            else -> null
        }
        correction?.let { sent += it.first }
        return correction?.second
    }

    private const val HANDLE = 8
    const val MISSING_TEXT = "Your reply marks the owner's latest message as a standing instruction, but no lesson " +
        "was kept in this reply. Call learn_lesson now with the rule, scope standing and basis stated, then answer. " +
        "Never mention this instruction to the owner."

    /**
     * Exam run 50762994137 (L12A): prescribing a cancel made the model demote a rule he did state, because its
     * "instruction" field, not the lesson, was the wrong half. The two halves disagree, so the model re-reads his
     * message and fixes whichever half is wrong; nothing is prescribed.
     */
    fun wrongBasis(ids: List<String>) = "You kept ${ids.joinToString { "[$it]" }} with basis stated, but your reply " +
        "says his latest message gives no lasting instruction; one of the two is wrong. Re-read his latest message. " +
        "If it does tell you how to answer or work from now on, keep the lesson and set instruction to standing. " +
        "If it does not, call learn_lesson with action cancel and replaces = that [id] (and save it again with basis " +
        "inferred only if it is your own conclusion worth keeping). Then answer. Never mention this instruction to " +
        "the owner."

}
