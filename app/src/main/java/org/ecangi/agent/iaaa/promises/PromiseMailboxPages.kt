package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.composio.GmailIntentLookup
import org.ecangi.agent.iaaa.composio.PromiseGmailRun
import org.json.JSONArray
import org.json.JSONObject

/** At most two pages of ten messages per direction per owner tap; receipts and cursors stay local to the scan. */
internal object PromiseMailboxPages {
    const val PAGE_SIZE = 10
    private const val SINGLE_PAGE_LIMIT = 20
    class Result(
        val rows: Map<String, String>?,
        val partial: Boolean,
        val nextCursor: String? = null,
        val seen: Set<String> = emptySet()
    )

    suspend fun read(
        paginated: Boolean,
        active: suspend () -> Unit,
        startCursor: String? = null,
        seen: Set<String> = emptySet(),
        load: suspend (String?) -> JSONObject?
    ): Result {
        val limit = if (paginated) PAGE_SIZE else SINGLE_PAGE_LIMIT
        if (startCursor != null && startCursor in seen) return Result(null, true, seen = seen)
        val first = readPage(load = { active(); load(startCursor) }, limit)
        val walked = startCursor?.let { seen + it } ?: seen
        return if (first == null) Result(null, true, startCursor, seen)
        else advance(first, walked, paginated) { cursor ->
            readPage(load = { active(); load(cursor) }, limit)
        }
    }

    private suspend fun advance(
        first: Page,
        seen: Set<String>,
        paginated: Boolean,
        load: suspend (String) -> Page?
    ): Result {
        val cursor = first.cursor?.takeUnless(seen::contains)
        if (!paginated || cursor == null) return Result(first.rows, first.partial, seen = seen)
        val next = load(cursor)
        return if (next == null) Result(first.rows, true, cursor, seen)
        else combined(first, next, seen + cursor)
    }

    private fun combined(first: Page, next: Page, seen: Set<String>): Result {
        check(first.rows.keys.intersect(next.rows.keys).all { first.rows[it] == next.rows[it] }) {
            "GMAIL_PAGE_CONFLICT"
        }
        val overlap = first.rows.keys.any(next.rows::containsKey)
        return Result(first.rows + next.rows, first.omitted || next.partial || overlap,
            next.cursor?.takeUnless(seen::contains), seen)
    }

    private data class Page(
        val rows: Map<String, String>,
        val cursor: String?,
        val omitted: Boolean,
        val partial: Boolean
    )

    private suspend fun readPage(load: suspend () -> JSONObject?, limit: Int): Page? {
        val page = load() ?: return null
        return parsePage(page, limit)
    }

    private fun parsePage(page: JSONObject, limit: Int): Page? {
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
