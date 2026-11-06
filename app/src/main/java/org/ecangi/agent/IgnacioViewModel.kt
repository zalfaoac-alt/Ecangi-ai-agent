package org.ecangi.agent

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Chat presentation state. Existing JSON persistence and task execution are unchanged. */
data class IgnacioChatState(
    val conversations: List<Conversation> = emptyList(),
    val messages: List<ChatLine> = emptyList(),
    val currentChatId: String = "",
    val input: String = "",
    val busy: Boolean = false
)

class IgnacioViewModel : ViewModel() {
    private val mutableChat = MutableStateFlow(IgnacioChatState())
    val chat: StateFlow<IgnacioChatState> = mutableChat.asStateFlow()

    fun initialize(conversations: List<Conversation>, selected: Conversation, messages: List<ChatLine>) {
        if (mutableChat.value.currentChatId.isBlank()) {
            mutableChat.update { it.copy(conversations = conversations, currentChatId = selected.id, messages = messages) }
        }
    }
    fun setInput(value: String) { mutableChat.update { it.copy(input = value) } }
    fun appendInput(value: String) { mutableChat.update { it.copy(input = (it.input.trimEnd() + " " + value.trim()).trim()) } }
    fun setBusy(value: Boolean) { mutableChat.update { it.copy(busy = value) } }
    fun setConversations(value: List<Conversation>) { mutableChat.update { it.copy(conversations = value) } }
    fun appendMessage(value: ChatLine) { mutableChat.update { it.copy(messages = it.messages + value) } }
    fun showConversation(id: String, lines: List<ChatLine>, conversations: List<Conversation>? = null) {
        mutableChat.update { it.copy(currentChatId = id, messages = lines, conversations = conversations ?: it.conversations) }
    }
    fun refreshMessagesIfCurrent(id: String, lines: List<ChatLine>) {
        mutableChat.update { if (it.currentChatId == id) it.copy(messages = lines) else it }
    }
}
