package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatResearchReviewTest {
    @Test fun onlySuccessfullyReadPagesAreNamedOnceInReview() {
        val read = ToolExecutionRecord("read", "read_web_page", true,
            """{"url":"https://fixture.invalid/p","success":true,"sourceId":"11111111-1111-4111-8111-111111111111","text":"fact"}""")
        val refused = ToolExecutionRecord("refused", "read_web_page", false,
            """{"url":"https://fixture.invalid/no","sourceId":"unread"}""")
        val search = ToolExecutionRecord("search", "web_search", true, """{"results":[]}""")
        val text = ChatResearchReview.pagesRead(listOf(read, read, refused, search))
        assertEquals(1, text.lines().count { it.contains("[1] (sourceId 11111111-1111-4111-8111-111111111111): https://fixture.invalid/p") })
        assertFalse(text.contains("unread"))
        assertTrue(ChatResearchReview.pagesRead(listOf(refused, search)).isEmpty())
    }

    @Test fun searchWithoutReadableEvidenceNeverInvitesInventedCitations() {
        val raw = """{"mode":"chat","answer":"Unverified answer","citations":[]}"""
        val search = ToolExecutionRecord("search", "web_search", true, """{"results":[]}""")
        val review = requireNotNull(ChatResearchReview.review(raw, listOf(search)))
        assertTrue(review.contains("Do not invent citations"))
        assertFalse(review.contains("Pages read in this reply"))
    }
}
