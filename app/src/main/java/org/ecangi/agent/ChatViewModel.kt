package org.ecangi.agent

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ChatUiState(
    val message: String = "",
    val currentChatId: String = "",
    val lines: List<ChatLine> = emptyList(),
    val conversations: List<Conversation> = emptyList(),
    val status: String = "",
    val busy: Boolean = false,
    val isLoading: Boolean = false
)

class ChatViewModel(app: Application, private val savedStateHandle: SavedStateHandle) : AndroidViewModel(app) {
    private val chat = RoomChatRepository(app)
    private val messageFlow = MutableStateFlow("")
    private val chatIdFlow = savedStateHandle.getStateFlow("chatId", "")
    private val partialVoiceFlow = MutableStateFlow("")
    val partialVoice: StateFlow<String> = partialVoiceFlow
    private val statusFlow = MutableStateFlow("")
    private val busyFlow = MutableStateFlow(false)
    val isLoading = MutableStateFlow(false)

    private val conversationsFlow = chat.list()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val linesFlow = chatIdFlow.flatMapLatest { id ->
        if (id.isBlank()) flowOf(emptyList()) else chat.read(id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val pendingTasks = PersistentTaskEngine(app).list()
    init {
        viewModelScope.launch {
            combine(chatIdFlow, pendingTasks) { id, tasks ->
                tasks.any { it.chatId == id && (it.state == TaskState.QUEUED || it.state == TaskState.RUNNING) }
            }.collect { active -> isLoading.value = active }
        }
    }
    val state: StateFlow<ChatUiState> = combine(
        messageFlow, chatIdFlow, linesFlow, conversationsFlow, statusFlow, busyFlow, isLoading
    ) { values ->
        ChatUiState(
            message = values[0] as String,
            currentChatId = values[1] as String,
            lines = values[2] as List<ChatLine>,
            conversations = values[3] as List<Conversation>,
            status = values[4] as String,
            busy = values[5] as Boolean,
            isLoading = (values[5] as Boolean) || (values[6] as Boolean)
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ChatUiState())

    init { viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) { SovereignMigration.ensure(app) }
            val first = chat.list().first().firstOrNull()
                ?: withContext(Dispatchers.IO) { chat.create() }
            if (chatIdFlow.value.isBlank()) savedStateHandle["chatId"] = first.id
        } catch (e: Exception) {
            // Show actionable diagnostics without leaking credentials, HTTP response bodies,
            // prompts, or personally identifiable request data into the UI.
            val causes = generateSequence(e as Throwable?) { it.cause }.take(8).toList()
            val http = causes.filterIsInstance<GroqHttpException>().firstOrNull()
            val providerHttp = causes.filterIsInstance<ProviderHttpException>().firstOrNull()
            val diagnostic = when {
                http != null -> "Groq HTTP ${http.statusCode}"
                providerHttp != null -> "${providerHttp.providerName} HTTP ${providerHttp.statusCode}"
                causes.any { it is java.net.SocketTimeoutException } -> "SocketTimeoutException: Network timeout"
                causes.any { it is java.net.UnknownHostException } -> "UnknownHostException: DNS unavailable"
                causes.any { it is javax.net.ssl.SSLException } -> "SSLException: TLS connection failed"
                causes.any { it is java.net.ConnectException } -> "ConnectException: Connection refused"
                causes.any { it is java.io.IOException } -> "IOException: Network request failed"
                else -> {
                    val safeMessage = when (e) {
                        is IllegalStateException, is IllegalArgumentException ->
                            e.message.orEmpty().take(180)
                                .replace(Regex("(?i)(sk-[a-z0-9_-]{8,}|Bearer\\s+[^\\s]+|AIza[a-z0-9_-]{20,})"), "[REDACTED]")
                        else -> ""
                    }
                    e.javaClass.simpleName + if (safeMessage.isBlank()) "" else ": $safeMessage"
                }
            }
            Log.e("IgnacioChat", "Request failed: $diagnostic")
            status("خطأ: $diagnostic")
        } finally { busyFlow.value = false }
    }
}
