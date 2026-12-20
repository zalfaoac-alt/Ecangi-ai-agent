package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.composio.GmailIntentLookup
import org.ecangi.agent.iaaa.composio.PromiseGmailRun
import org.json.JSONArray
import org.json.JSONObject

/** At most two pages of ten messages per direction; receipts and cursors stay local to the scan. */
internal object PromiseMailboxPages {
    data class Result(val rows: Map<String, String>?, val partial: Boolean)

    suspend fun read(
        paginated: Boolean,
        active: suspend () -> Unit,
        load: suspend (String?) -> JSONObject?
    ): Result {
        val limit = if (paginated) 10 else 20
        val first = readPage(load = { active(); load(null) }, limit) ?: return Result(null, true)
        if (!paginated || first.cursor == null) return Result(first.rows, first.partial)
        val next = readPage(load = { active(); load(first.cursor) }, limit) ?: return Result(first.rows, true)
        check(first.rows.keys.intersect(next.rows.keys).all { first.rows[it] == next.rows[it] }) {
            "GMAIL_PAGE_CONFLICT"
        }
        val overlap = first.rows.keys.any(next.rows::containsKey)
        return Result(first.rows + next.rows, first.omitted || next.partial || overlap)
    }

    private data class Page(
        val rows: Map<String, String>,
        val cursor: String?,
        val omitted: Boolean,
        val partial: Boolean
    )

    private suspend fun readPage(load: suspend () -> JSONObject?, limit: Int): Page? {
        val page = load() ?: return null
        val omitted = page.optInt("omitted", -1)
        val rows = page.optJSONArray("messages") ?: return null
        check(omitted >= 0 && rows.length() <= limit) { "GMAIL_LIST_INVALID" }
        val more = page.opt("more")
        val cursor = PromiseGmailRun.validCursor(page.opt("promise_next_page")).takeIf { more == true }
        return Page(observations(rows), cursor, omitted > 0, more != false || omitted > 0)
    }

    private fun observations(rows: JSONArray): Map<String, String> = buildMap {
        repeat(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            val id = checkNotNull(GmailIntentLookup.id(row.opt("message_id"))) { "GMAIL_MESSAGE_ID_INVALID" }
            val thread = checkNotNull(GmailIntentLookup.id(row.opt("thread_id"))) { "GMAIL_THREAD_ID_INVALID" }
            check(put(id, thread) == null) { "GMAIL_LIST_DUPLICATE_MESSAGE" }
        }
    }
}
