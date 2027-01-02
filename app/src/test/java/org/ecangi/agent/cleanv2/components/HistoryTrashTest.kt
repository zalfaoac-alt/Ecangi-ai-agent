package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.cleanv2.ChatSession
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTrashTest {
    @Test fun beforeAChatIsDeletedHeIsToldWhatGoesAndWhatStays() {
        val chat = ChatSession("a", "رحلة", listOf(ChatMessage("user", "x")), 1, trashed = true)
        val one = speaking("en") { deletionWarning(listOf(chat)) }
        assertTrue(one, one.contains("“رحلة”") && one.contains("cannot be undone") && one.contains("backup"))
        assertTrue(speaking("fr") { deletionWarning(listOf(chat, chat.copy(id = "b"))) }.contains("corbeille (2)"))
    }
}
