package org.ecangi.agent.cleanv2

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import java.util.UUID

/** An Activity-retained, RAM-only draft. It does not hold a request, permission or executed action. */
internal class ChatDraftSessionModel : ViewModel() {
    var sessionId by mutableStateOf("")
    var temporaryId by mutableStateOf<String?>(null)
    var draftText by mutableStateOf("")
    var attachmentName by mutableStateOf<String?>(null)

    /** Reopen the exact selected conversation, never another conversation with the retained draft. */
    fun reopen(sessions: List<ChatSession>): ChatSession? {
        if (sessionId.isEmpty()) {
            val previous = ChatHistoryManager.startupSession(sessions)
            sessionId = previous?.id ?: UUID.randomUUID().toString()
            return previous
        }
        if (temporaryId == sessionId) {
            attachmentName = null
            return null
        }
        val matching = sessions.firstOrNull { it.id == sessionId }
        if (matching?.trashed == true) {
            sessionId = UUID.randomUUID().toString()
            temporaryId = null
            draftText = ""
            attachmentName = null
            return null
        }
        return matching
    }

    override fun onCleared() {
        sessionId = ""
        temporaryId = null
        draftText = ""
        attachmentName = null
    }
}

/**
 * While an Activity is destroyed for a configuration change, Compose detaches the focused editor and its
 * blur reports the editor's last synced buffer, which can be older than the retained draft (observed:
 * 23 characters replaced by an empty value, then shown empty after recreation). No owner can type into a
 * destroyed screen, so such a write is never an edit; any write while the screen is alive is kept,
 * including a deliberate deletion to an empty draft.
 */
internal fun acceptsEditorWrite(state: Lifecycle.State?): Boolean = state != Lifecycle.State.DESTROYED
