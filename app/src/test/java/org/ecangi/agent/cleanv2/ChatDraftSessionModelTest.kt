package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class ChatDraftSessionModelTest {
    @Test fun reopensTheSelectedSavedConversationNotTheNewestOne() {
        val draft = ChatDraftSessionModel()
        val selected = ChatSession("selected", "Selected", emptyList(), 1)
        val newest = ChatSession("newest", "Newest", emptyList(), 2)
        assertEquals(selected, draft.reopen(listOf(selected)))
        draft.draftText = "unsent fixture"
        draft.attachmentName = "local.txt"
        assertEquals(selected, draft.reopen(listOf(newest, selected)))
        assertEquals("unsent fixture", draft.draftText)
        assertEquals("local.txt", draft.attachmentName)
    }

    @Test fun aTemporaryDraftNeverRetrievesOrConvertsToTheSavedSession() {
        val draft = ChatDraftSessionModel().apply { sessionId = "temporary"; temporaryId = sessionId }
        draft.draftText = "synthetic unsent private fixture"
        draft.attachmentName = "not allowed"
        assertNull(draft.reopen(listOf(ChatSession("saved", "Saved", emptyList(), 2))))
        assertEquals("temporary", draft.sessionId)
        assertFalse(TemporaryChat.saved(draft.sessionId, draft.temporaryId))
        assertEquals("synthetic unsent private fixture", draft.draftText)
        assertNull(draft.attachmentName)
    }

    @Test fun aTrashedSelectionDropsItsDraftRatherThanSwitchingItToAnotherChat() {
        val draft = ChatDraftSessionModel()
        val selected = ChatSession("picked", "Picked", emptyList(), 1)
        draft.reopen(listOf(selected))
        draft.draftText = "belongs to picked"
        draft.attachmentName = "local.txt"
        assertNull(draft.reopen(listOf(selected.copy(trashed = true), ChatSession("other", "Other", emptyList(), 2))))
        assertNotEquals("picked", draft.sessionId)
        assertNotEquals("other", draft.sessionId)
        assertTrue(draft.draftText.isEmpty())
        assertNull(draft.attachmentName)
    }

    @Test fun onlyADestroyedScreenCannotWriteTheRetainedDraft() {
        assertFalse(acceptsEditorWrite(androidx.lifecycle.Lifecycle.State.DESTROYED))
        listOf(androidx.lifecycle.Lifecycle.State.INITIALIZED, androidx.lifecycle.Lifecycle.State.CREATED,
            androidx.lifecycle.Lifecycle.State.STARTED, androidx.lifecycle.Lifecycle.State.RESUMED)
            .forEach { assertTrue("live screen $it keeps owner edits", acceptsEditorWrite(it)) }
        assertTrue("a host without a lifecycle is not blocked", acceptsEditorWrite(null))
    }
}
