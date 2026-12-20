package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PromiseMailboxPagesTest {
    private fun page(id: String, parent: String, cursor: String?) = JSONObject()
        .put("omitted", 0).put("more", cursor != null).put("promise_next_page", cursor)
        .put("messages", JSONArray().put(JSONObject().put("message_id", id).put("thread_id", parent)))

    @Test fun conflictingOverlapIsNotTreatedAsAnAuthorizedThread() = runBlocking {
        val result = runCatching {
            PromiseMailboxPages.read(paginated = true, active = {}) { cursor ->
                if (cursor == null) page("message_one", "thread_one", "cursor")
                else page("message_one", "thread_other", null)
            }
        }.exceptionOrNull()
        assertEquals("GMAIL_PAGE_CONFLICT", result?.message)
    }

    @Test fun unavailableSecondPageRetainsOnlyTheFirstVerifiedRows() = runBlocking {
        val result = PromiseMailboxPages.read(paginated = true, active = {}) { cursor ->
            if (cursor == null) page("message_one", "thread_one", "cursor") else null
        }
        assertEquals(mapOf("message_one" to "thread_one"), result.rows)
        assertTrue(result.partial)
    }
}
