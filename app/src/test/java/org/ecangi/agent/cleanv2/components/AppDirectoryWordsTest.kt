package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.composio.AppDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppDirectoryWordsTest {
    private val app = AppDirectory.App("notion", "Notion", "Pages", null, noSignIn = false, ready = true)

    @Test fun noListIsExplainedByItsRealCause() {
        val said = listOf(AppDirectoryWords.none(true, true), AppDirectoryWords.none(false, false),
            AppDirectoryWords.none(false, true))
        assertEquals(3, said.toSet().size)
        val forty = AppDirectory.Found(List(40) { app.copy(slug = "s$it") }, 900)
        assertTrue(AppDirectoryWords.cut(forty).startsWith("Showing 40 of 900"))   // Dot M22
        assertEquals("", AppDirectoryWords.cut(forty.copy(total = 40)))
    }
}
