package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.PendingToolApproval
import org.ecangi.agent.iaaa.diag.Stamp
import org.json.JSONObject
import java.util.Locale

/**
 * The one text of an approval, the same in the chat and in the bottom panel: words, never the program's own
 * writing.
 */
internal class ApprovalText(val head: String, val body: String) {
    val whole: String get() = listOf(head, body).filter { it.isNotBlank() }.joinToString("\n")

    companion object {
        private const val NIGHT = "overnight_add"

        /** A plain sentence where Eagle knows the tool, otherwise what the action touches and everything it holds. */
        fun of(request: PendingToolApproval, arabic: Boolean): ApprovalText {
            val unseen = if (request.tool == NIGHT) ApprovalWords.NIGHT_UNSEEN else emptySet()
            val plain = ApprovalPhrases.sentence(request.tool, request.preview, arabic)
                ?: ApprovalWords.lines(request.preview, arabic, unseen)?.takeIf { request.target == request.tool }
            return if (plain != null) ApprovalText(plain, "") else ApprovalText(request.target, request.preview)
        }
    }
}

/** An action's data in his language, every value visible. */
internal fun ownerWords(data: JSONObject): String =
    ApprovalWords.lines(data.toString(), Locale.getDefault().language == "ar") ?: data.toString()

private const val MILLIS_FROM = 100_000_000_000L
private const val SECOND = 1000L

/** A moment counted in seconds or milliseconds is a date and a time to him; every other value is as it was. */
internal fun seenValue(key: String, value: Any): Any =
    if (key == "timestamp" && value is Number) Stamp.full(value.toLong().let { if (it < MILLIS_FROM) it * SECOND else it })
    else value
