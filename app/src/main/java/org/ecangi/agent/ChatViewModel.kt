package org.ecangi.agent

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ChatUiState(
    val message: String = "",
    val displayMessage: String = "",
    val currentChatId: String = "",
    val lines: List<ChatLine> = emptyList(),
    val conversations: List<Conversation> = emptyList(),
    val status: String = "",
    val busy: Boolean = false
)

class ChatViewModel(app: Application, private val savedStateHandle: SavedStateHandle) : AndroidViewModel(app) {
    private val chat = RoomChatRepository(app)
    private val messageFlow = MutableStateFlow("")
    private val chatIdFlow = savedStateHandle.getStateFlow("chatId", "")
    private val partialVoiceFlow = MutableStateFlow("")
    private val statusFlow = MutableStateFlow("")
    private val busyFlow = MutableStateFlow(false)

    private val conversationsFlow = chat.list()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val linesFlow = chatIdFlow.flatMapLatest { id ->
        if (id.isBlank()) flowOf(emptyList()) else chat.read(id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val state: StateFlow<ChatUiState> = combine(
        messageFlow, chatIdFlow, linesFlow, conversationsFlow, statusFlow, busyFlow, partialVoiceFlow
    ) { values ->
        ChatUiState(
            message = values[0] as String,
            displayMessage = if ((values[6] as String).isBlank()) values[0] as String else ((values[0] as String).trimEnd() + " " + (values[6] as String)).trim(),
            currentChatId = values[1] as String,
            lines = values[2] as List<ChatLine>,
            conversations = values[3] as List<Conversation>,
            status = values[4] as String,
            busy = values[5] as Boolean
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ChatUiState())

    init { viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) { SovereignMigration.ensure(app) }
            val first = chat.list().first().firstOrNull()
                ?: withContext(Dispatchers.IO) { chat.create() }
            if (chatIdFlow.value.isBlank()) savedStateHandle["chatId"] = first.id
        } catch (e: Exception) { status("Room initialization failed: ${e.message}") }
    } }

    fun message(value: String) { messageFlow.value = value }
    fun partialVoice(value: String) { partialVoiceFlow.value = value }
    fun finalVoice(value: String) { partialVoiceFlow.value = ""; messageFlow.value = (messageFlow.value.trimEnd() + " " + value.trim()).trim() }
    fun status(value: String) { statusFlow.value = value }
    suspend fun loadChat(id: String) { savedStateHandle["chatId"] = id }
    suspend fun newChat() {
        val item = withContext(Dispatchers.IO) { chat.create() }
        savedStateHandle["chatId"] = item.id
    }

    suspend fun submit(onTask: (PersistentTask, String) -> Unit, key: String) {
        val request = messageFlow.value.trim()
        val id = chatIdFlow.value
        if (busyFlow.value || request.isBlank() || id.isBlank()) return
        if (key.isBlank()) { status("Configure your provider API key in Settings."); return }
        busyFlow.value = true
        try {
            val task = withContext(Dispatchers.IO) {
                val created = PersistentTaskEngine(getApplication()).enqueueWithMessage(id, request)
                created
            }
            messageFlow.value = ""
            onTask(task, id)
            status("Task queued. Open Tasks to review progress.")
        } catch (e: Exception) { status("Could not save task: ${e.message}") }
        finally { busyFlow.value = false }
    }
}
