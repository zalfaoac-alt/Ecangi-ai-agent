package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Test

/** PRC-13: the trash is emptied only after the time he chose, counted from the day the chat went there. */
class RetentionTest {
    private val day = 86_400_000L
    private fun chat(id: String, trashed: Boolean = true, revision: Long = 1) =
        ChatSession(id, id, emptyList(), 0, trashed, revision)
    private fun due(chats: List<ChatSession>, seen: Map<String, Long>, days: Int, now: Long) =
        Retention.plan(chats, seen, days, now).due.map { it.id }

    @Test fun nothingGoesUnlessHeChoseATime() = assertEquals(emptyList<String>(),
        due(listOf(chat("a")), mapOf("a:1" to 0L), 0, 9999 * day))

    @Test fun onlyChatsInTheTrashForTheWholeTimeGo() {
        val chats = listOf(chat("old"), chat("new"), chat("kept", trashed = false))
        val seen = mapOf("old:1" to 0L, "new:1" to day, "kept:1" to 0L)
        assertEquals(emptyList<String>(), due(chats, seen, 30, 30 * day - 1))
        assertEquals(listOf("old"), due(chats, seen, 30, 30 * day))
    }

    @Test fun aChatSeenForTheFirstTimeOrPutBackStartsAnew() {
        val plan = Retention.plan(listOf(chat("a", revision = 3)), mapOf("a:1" to 0L), 30, 90 * day)
        assertEquals(emptyList<ChatSession>(), plan.due)
        assertEquals(mapOf("a:3" to 90 * day), plan.seen)
    }

    @Test fun aClockThatWasWrongDoesNotHurryIt() {
        val plan = Retention.plan(listOf(chat("a")), mapOf("a:1" to 500 * day), 30, 10 * day)
        assertEquals(emptyList<ChatSession>(), plan.due)
        assertEquals(500 * day, plan.seen["a:1"])
    }

    @Test fun invalidNegativeFirstSeenTimeDoesNotAuthorizePrematureDeletion() {
        val now = 90 * day
        val plan = Retention.plan(listOf(chat("a")), mapOf("a:1" to -1L), 30, now)
        assertEquals(emptyList<ChatSession>(), plan.due)
        assertEquals(now, plan.seen["a:1"])
    }

    @Test fun malformedStoredTimesAreNotSilentlyCoercedToTheEpoch() {
        val seen = org.json.JSONObject().put("valid", 123L).put("negative", -5L)
            .put("string", "0").put("fraction", 1.5).put("null", org.json.JSONObject.NULL)
        assertEquals(mapOf("valid" to 123L), Retention.seenTimes(seen))
    }

    @Test fun rollingBackAndRestoringTheClockCannotAgeATrashedConversationByMonths() {
        val chats = listOf(chat("a"))
        val originally = mapOf("a:1" to 500 * day)
        val back = Retention.plan(chats, originally, 30, 10 * day)
        val restored = Retention.plan(chats, back.seen, 30, 500 * day)
        assertEquals("no elapsed retention time was established", emptyList<ChatSession>(), restored.due)
    }

    @Test fun theChoicesGoRoundAndSayWhatTheyDo() = speaking("en") {
        assertEquals(listOf(30, 90, 365, 0), generateSequence(Retention.next(0), Retention::next).take(4).toList())
        assertEquals("Emptying the chat trash: after 30 days", Retention.title(30))
        assertEquals("Emptying the chat trash: you empty it", Retention.title(0))
    }
}
