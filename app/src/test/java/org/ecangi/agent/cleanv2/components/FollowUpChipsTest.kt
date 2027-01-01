package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.ChatSuggestions
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowUpChipsTest {
    @Test fun nothingToShowForEmptyModelReply() { assertTrue(ChatSuggestions.parse("NONE", "q").isEmpty()) }
}
