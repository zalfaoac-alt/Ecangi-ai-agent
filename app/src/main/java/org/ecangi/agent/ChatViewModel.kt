package org.ecangi.agent

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ChatUiState(
    val page: String = "Chat",
    val message: String = "",
    val currentChatId: String = "",
    val lines: List<ChatLine> = emptyList(),
    val conversations: List<Conversation> = emptyList(),
    val tasks: List<PersistentTask> = emptyList(),
    val status: String = "",
    val busy: Boolean = false
)

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val chat = RoomChatRepository(app)
    private val engine = PersistentTaskEngine(app)
    private val mutable = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = mutable

    init { viewModelScope.launch { initialize() } }

    private suspend fun initialize() {
        try {
            withContext(Dispatchers.IO) { SovereignMigration.ensure(getApplication()) }
            refreshChats()
            val first = mutable.value.conversations.firstOrNull()
                ?: withContext(Dispatchers.IO) { chat.create() }
            refreshChats()
            loadChat(first.id)
            refreshTasks()
        } catch (e: Exception) { status("Room initialization failed: ${e.message}") }
    }

    fun page(value: String) { mutable.value = mutable.value.copy(page = value) }
    fun message(value: String) { mutable.value = mutable.value.copy(message = value) }
    fun status(value: String) { mutable.value = mutable.value.copy(status = value) }

    suspend fun refreshChats() {
        val items = withContext(Dispatchers.IO) { chat.list() }
        mutable.value = mutable.value.copy(conversations = items)
    }
    suspend fun refreshTasks() {
        val items = withContext(Dispatchers.IO) { engine.list() }
        mutable.value = mutable.value.copy(tasks = items)
    }
    suspend fun loadChat(id: String) {
        val items = withContext(Dispatchers.IO) { chat.read(id) }
        mutable.value = mutable.value.copy(currentChatId = id, lines = items)
    }
    suspend fun newChat() {
        val item = withContext(Dispatchers.IO) { chat.create() }
        refreshChats()
        loadChat(item.id)
        page("Chat")
    }
    suspend fun submit(onTask: (PersistentTask, String) -> Unit, key: String) {
        val before = mutable.value
        if (before.busy || before.message.isBlank()) return
        if (key.isBlank()) { status("Configure your provider API key in Settings."); return }
        mutable.value = before.copy(busy = true)
        try {
            val request = before.message.trim()
            val task = withContext(Dispatchers.IO) {
                val created = engine.enqueue(request)
                chat.append(before.currentChatId, ChatLine("user", request))
                created
            }
            mutable.value = mutable.value.copy(message = "")
            refreshChats()
            loadChat(before.currentChatId)
            refreshTasks()
            onTask(task, before.currentChatId)
            status("Task queued. Open Tasks to review progress.")
        } catch (e: Exception) { status("Could not save task: ${e.message}") }
        finally { mutable.value = mutable.value.copy(busy = false) }
    }
}
