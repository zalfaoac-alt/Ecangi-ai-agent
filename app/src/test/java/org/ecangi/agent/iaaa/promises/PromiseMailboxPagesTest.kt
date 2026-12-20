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
    @Test fun boundedPassCanContinuePastTwentyWithoutRestartingTheQuery() = runBlocking {
        fun batch(offset: Int, cursor: String?): JSONObject {
            val rows = JSONArray()
            (offset until offset + 10).forEach { n ->
                rows.put(JSONObject().put("message_id", "message_$n").put("thread_id", "thread$n"))
            }
            return JSONObject().put("omitted", 0).put("more", cursor != null)
                .put("promise_next_page", cursor).put("messages", rows)
        }
        val requests = mutableListOf<String?>()
        val load: suspend (String?) -> JSONObject = { cursor ->
            requests += cursor
            when (cursor) {
                null -> batch(0, "page2")
                "page2" -> batch(10, "page3")
                "page3" -> batch(20, null)
                else -> error("Unexpected cursor")
            }
        }
        val first = PromiseMailboxPages.read(true, {}, load = load)
        val older = PromiseMailboxPages.read(true, {}, startCursor = first.nextCursor, load = load)
        assertEquals(20, first.rows?.size)
        assertEquals(10, older.rows?.size)
        assertEquals("thread20", older.rows?.get("message_20"))
        assertEquals(listOf(null, "page2", "page3"), requests)
        assertTrue(first.partial)
        assertEquals(false, older.partial)
        assertEquals(null, older.nextCursor)
    }

    @Test fun replayedCursorStopsWithinTheSamePass() = runBlocking {
        val requests = mutableListOf<String?>()
        val result = PromiseMailboxPages.read(true, {}, startCursor = "same") { cursor ->
            requests += cursor
            page("message_one", "thread_one", "same")
        }
        assertEquals(listOf("same"), requests)
        assertEquals(null, result.nextCursor)
        assertTrue(result.partial)
    }
    @Test fun aCursorSeenInAnEarlierPassNeverDispatchesAgain() = runBlocking {
        val requests = mutableListOf<String?>()
        val result = PromiseMailboxPages.read(true, {}, startCursor = "page3", seen = setOf("page2")) { cursor ->
            requests += cursor
            page("message_one", "thread_one", "page2")
        }
        assertEquals(listOf("page3"), requests)
        assertEquals(null, result.nextCursor)
        assertTrue(result.partial)
    }
}
