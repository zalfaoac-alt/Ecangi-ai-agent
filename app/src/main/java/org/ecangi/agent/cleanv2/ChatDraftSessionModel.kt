package org.ecangi.agent.cleanv2

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import java.util.UUID

/** An Activity-retained, RAM-only draft. It does not hold a request, permission or executed action. */
internal class ChatDraftSessionModel : ViewModel() {
    var sessionId by mutableStateOf("")
    var temporaryId by mutableStateOf<String?>(null)
    private var draftState by mutableStateOf("")
    var draftText: String
        get() = draftState
        set(value) {
            val previous = draftState.length
            draftState = value
            if (previous != value.length) android.util.Log.i("EagleDraftWriter",
                "write model=${System.identityHashCode(this)} private=${temporaryId == sessionId} previous=$previous next=${value.length}",
                Throwable("draft writer"))
        }
    var attachmentName by mutableStateOf<String?>(null)

    /** Reopen the exact selected conversation, never another conversation with the retained draft. */
    fun reopen(sessions: List<ChatSession>): ChatSession? {
        android.util.Log.i("EagleDraftWriter", "reopen model=${System.identityHashCode(this)} private=${temporaryId == sessionId} length=${draftState.length}")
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
        android.util.Log.i("EagleDraftWriter", "cleared model=${System.identityHashCode(this)} length=${draftState.length}")
        sessionId = ""
        temporaryId = null
        draftText = ""
        attachmentName = null
    }
}
