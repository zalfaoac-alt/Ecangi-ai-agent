package org.ecangi.agent.iaaa.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpTextCutTest {
    @Test fun shortTextIsUntouched() { val c = McpTextCut.cut("abc", 5); assertEquals("abc",
        c.text); assertFalse(c.truncated) }

    @Test fun aCutNeverSplitsAnEmoji() {
        val c = McpTextCut.cut("ab" + "\uD83D\uDE00" + "cd", 3)
        assertTrue(c.truncated); assertEquals("ab", c.text)
    }
}
