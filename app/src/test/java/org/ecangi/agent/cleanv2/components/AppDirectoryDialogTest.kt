package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.composio.AppDirectory
import org.ecangi.agent.iaaa.composio.ComposioAccounts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppDirectoryDialogTest {
    private val app = AppDirectory.App("notion", "Notion", "Pages", null, noSignIn = false, ready = true)
    private fun live(state: String) = listOf(ComposioAccounts.Row("ca_1", "notion", "me", state))

    @Test fun eachStateOfALinkIsSaidInItsOwnWords() {
        val words = listOf(AppDirectoryWords.state(app, live("connected")), AppDirectoryWords.state(app, live("expired")),
            AppDirectoryWords.state(app, live("pending")), AppDirectoryWords.state(app, emptyList()),
            AppDirectoryWords.state(app.copy(ready = false), emptyList()), AppDirectoryWords.state(app.copy(noSignIn = true), null))
        assertEquals(words.toString(), words.size, words.toSet().size)
        assertTrue(AppDirectoryWords.connected(app, live("connected")))
        assertFalse("an ended link is not a link", AppDirectoryWords.connected(app, live("expired")))
    }

    @Test fun noListIsExplainedByItsRealCause() {
        val said = listOf(AppDirectoryWords.none(true, true), AppDirectoryWords.none(false, false), AppDirectoryWords.none(false, true))
        assertEquals(3, said.toSet().size)
        val forty = AppDirectory.Found(List(40) { app.copy(slug = "s$it") }, 900)
        assertTrue(AppDirectoryWords.cut(forty).startsWith("Showing 40 of 900"))   // Dot M22
        assertEquals("", AppDirectoryWords.cut(forty.copy(total = 40)))
    }
}
