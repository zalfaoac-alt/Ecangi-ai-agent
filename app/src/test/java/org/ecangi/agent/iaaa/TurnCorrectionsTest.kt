package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnCorrectionsTest {
    private val tools = setOf("composio_search", "composio_execute", "remember", "web_search", "read_web_page")
    private fun envelope(mode: String = "chat", claimed: String = "", apps: String = "") =
        """{"mode":"$mode","answer":"x","citations":[],"claimed_actions":[$claimed],"apps":[$apps]}"""
    private fun rec(name: String) = ToolExecutionRecord("1", name, true, "{}")

    @Test fun aClaimedActionThatWasNeverCalledIsSentBackOnce() {
        val sent = mutableSetOf<String>()
        val text = envelope(claimed = "\"composio_execute\"", apps = "\"gmail\"")
        val first = TurnCorrections.next(text, "ما آخر رسائلي؟", emptyList(), tools, sent)
        assertEquals(TurnCorrections.claimedNotCalled(listOf("composio_execute")), first)
        // Then the app rule (still no Composio call), then nothing more: each kind at most once per turn.
        assertEquals(TurnCorrections.appWithoutTool(listOf("gmail")),
            TurnCorrections.next(text, "q", emptyList(), tools, sent))
        assertNull(TurnCorrections.next(text, "q", emptyList(), tools, sent))
    }

    @Test fun anAppAnswerWithoutAnyComposioCallIsSentBack() {
        val text = envelope(apps = "\"Gmail\"")
        val message = TurnCorrections.next(text, "هل وصلتني رسائل من ignace؟", emptyList(), tools, mutableSetOf())
        assertNotNull(message)
        assertTrue(message!!.contains("toolkit gmail"))
    }

    @Test fun nothingIsCorrectedWhenTheToolsReallyRan() {
        val text = envelope(claimed = "\"composio_execute\"", apps = "\"gmail\"")
        val ran = ToolExecutionRecord("2", "composio_execute", true, """{"success":true,"slug":"GMAIL_FETCH_EMAILS"}""")
        assertNull(TurnCorrections.next(text, "q", listOf(rec("composio_search"), ran), tools, mutableSetOf()))
    }

    @Test fun aSearchAloneOrAFailedRunDoesNotCountAsUsingTheApp() {
        val text = envelope(apps = "\"gmail\"")
        val failed = ToolExecutionRecord("2", "composio_execute", true, """{"success":false,"error":{"code":"NOT_FOUND"}}""")
        assertEquals(TurnCorrections.appWithoutTool(listOf("gmail")),
            TurnCorrections.next(text, "q", listOf(rec("composio_search"), failed), tools, mutableSetOf()))
    }

    @Test fun appsAreIgnoredWhenComposioIsNotOffered() {
        assertNull(TurnCorrections.next(envelope(apps = "\"gmail\""), "q", emptyList(), setOf("web_search"),
            mutableSetOf()))
    }

    @Test fun aClaimForAToolNotOfferedIsLeftToTheNativeReport() {
        assertNull(TurnCorrections.next(envelope(claimed = "\"dial\""), "q", emptyList(), tools, mutableSetOf()))
    }

    /** Free exam WR7 and CG16: an explanation was withheld because "done" held a word that is no tool. */
    @Test fun aNameThatIsNoToolIsSentBackOnce() {
        val sent = mutableSetOf<String>()
        val text = envelope(claimed = "\"explained_clause\"")
        assertEquals(TurnCorrections.NO_SUCH_ACTION, TurnCorrections.next(text, "q", emptyList(), tools, sent))
        assertNull(TurnCorrections.next(text, "q", emptyList(), tools, sent))
        assertNull(TurnCorrections.next(text, "q", listOf(rec("explained_clause")), tools, mutableSetOf()))
    }

    @Test fun researchWithoutReadingIsStillCorrected() {
        assertEquals(RESEARCH_WITHOUT_READING, TurnCorrections.next(envelope(mode = "research"), "q", emptyList(),
            tools, mutableSetOf()))
    }

    @Test fun appsFieldIsReadSafely() {
        assertEquals(listOf("gmail", "googlecalendar"),
            TurnCorrections.apps(envelope(apps = "\"gmail\",\"GoogleCalendar\",\"gmail\",\"bad slug!\",3")))
        assertEquals(emptyList<String>(), TurnCorrections.apps("not json"))
        assertEquals(emptyList<String>(), TurnCorrections.apps("""{"mode":"chat","answer":"x"}"""))
    }

    @Test fun anAnswerTheModelMarksCurrentNeedsAPageReadFirst() {
        val text = """{"mode":"chat","answer":"x","citations":[],"claimed_actions":[],"apps":[],"current":true}"""
        assertEquals(TurnCorrections.CURRENT_WITHOUT_READING,
            TurnCorrections.next(text, "q", emptyList(), tools, mutableSetOf()))
        val read = ToolExecutionRecord("r", "read_web_page", true, """{"text":"Gmail help: filters are created on the web."}""")
        assertNull(TurnCorrections.next(text, "q", listOf(read), tools, mutableSetOf()))
        assertNull(TurnCorrections.next(text.replace("true", "false"), "q", emptyList(), tools, mutableSetOf()))
    }

    @Test fun aFactTheModelOnlyRemembersIsLookedUpOnceAndOnlyWhereTheWebIsOpen() {
        val text = org.ecangi.agent.iaaa.cite.FreeAnswer.form(
            "عيد الاستقلال في 15 أيلول.\n\n===\nunread: yes", emptyList())
        val sent = mutableSetOf<String>()
        assertEquals(TurnCorrections.FACT_FROM_MEMORY, TurnCorrections.next(text, "q", emptyList(), tools, sent))
        assertNull(TurnCorrections.next(text, "q", emptyList(), tools, sent))
        // He closed the web himself, or a page was read: nothing is sent back.
        assertNull(TurnCorrections.next(text, "q", emptyList(), tools - "read_web_page", mutableSetOf()))
        val read = ToolExecutionRecord("r", "read_web_page", true, """{"text":"Independence day: 22 November."}""")
        assertNull(TurnCorrections.next(text, "q", listOf(read), tools, mutableSetOf()))
        val talk = org.ecangi.agent.iaaa.cite.FreeAnswer.form("أهلا بك.\n\n===\nunread: no", emptyList())
        assertNull(TurnCorrections.next(talk, "q", emptyList(), tools, mutableSetOf()))
    }
}
