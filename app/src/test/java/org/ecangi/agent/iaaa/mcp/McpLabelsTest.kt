package org.ecangi.agent.iaaa.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpLabelsTest {
    @Test fun summaryIsInTheOwnersLanguage() {
        assertEquals("green 1 · yellow 2 · red 3", McpLabels.summary(1, 2, 3, false))
        assertEquals("أخضر 1 · أصفر 2 · أحمر 3", McpLabels.summary(1, 2, 3, true))
    }

    @Test fun everyKnownCodeHasBothLanguagesAndNoCodeIsSilent() {
        listOf("AUTH", "SESSION_ENDED", "BAD_URL", "ALREADY_ADDED", "TOO_MANY_SERVERS", "UNSUPPORTED_VERSION",
            "NO_TOOLS", "NETWORK", "RATE_LIMITED", "HTTP_500", "ODD")
            .forEach { assertNotEquals(it, McpLabels.error(it, false), McpLabels.error(it, true));
                assertTrue(McpLabels.error(it, true)!!.isNotBlank()) }
        assertNull(McpLabels.error(null, true))
        assertTrue(McpLabels.error("HTTP_503", false)!!.contains("503"))
    }
}
