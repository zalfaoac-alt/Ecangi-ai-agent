package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.ChatSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTextTest {
    private val chat = ChatSession("a", "Trip plan", emptyList(), 1L)

    @Test fun pinAndArchiveLabelsFollowTheLanguageAndTheState() {
        assertEquals("تثبيت", HistoryText.pin("ar", false))
        assertEquals("Unpin", HistoryText.pin("en", true))
        assertEquals("Épingler", HistoryText.pin("fr", false))
        assertEquals("أرشفة", HistoryText.archive("ar", false))
        assertEquals("Désarchiver", HistoryText.archive("fr", true))
        assertEquals("Archive", HistoryText.archive("en", false))
    }

    @Test fun theDialogTitleNamesTheViewBeingShown() {
        assertEquals("Chat trash", HistoryText.title("en", trash = true, archive = true))
        assertEquals("Archived chats", HistoryText.title("en", trash = false, archive = true))
        assertEquals("المحادثات السابقة", HistoryText.title("ar", trash = false, archive = false))
        assertEquals("Corbeille", HistoryText.title("fr", trash = true, archive = false))
    }

    @Test fun theSwitchOffersTheOtherView() {
        assertEquals("Show archive", HistoryText.archiveSwitch("en", false))
        assertEquals("عرض المحادثات", HistoryText.archiveSwitch("ar", true))
        assertEquals("Voir les archives", HistoryText.archiveSwitch("fr", false))
    }

    @Test fun onlyAPinnedChatShowsThePinMark() {
        assertEquals("Trip plan", HistoryText.titled(chat))
        assertTrue(HistoryText.titled(chat.copy(pinned = true)).startsWith("📌 "))
    }
}
