package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class ChatPresentationThinkingFilterTest {
    @Test fun stripsInternalTagsOnlyFromRenderedAssistantText() {
        val shown = ChatPresentation.visible("<think>Hidden internal draft</think>\n" +
            "Conclusion: confirmed facts are not assumptions.")
        assertEquals("Conclusion: confirmed facts are not assumptions.", shown)
    }
}
