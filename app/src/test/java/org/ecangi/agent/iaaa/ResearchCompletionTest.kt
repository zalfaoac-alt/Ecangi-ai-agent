package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResearchCompletionTest {
    @Test fun completeTextRequiresNoToolsAndNoExplicitIncompleteReason() {
        assertEquals("verified candidate", ModelTurn(" verified candidate ", finishReason = "stop").completePlainTextOrNull())
        assertEquals("legacy", ModelTurn("legacy").completePlainTextOrNull())
        for (reason in listOf("length", "content_filter", "tool_calls", "unknown"))
            assertNull(ModelTurn("looks complete", finishReason = reason).completePlainTextOrNull())
        assertNull(ModelTurn("   ", finishReason = "stop").completePlainTextOrNull())
        assertNull(ModelTurn("inert", listOf(NativeToolCall("x", "arithmetic", "{}")), finishReason = "stop").completePlainTextOrNull())
    }
}
