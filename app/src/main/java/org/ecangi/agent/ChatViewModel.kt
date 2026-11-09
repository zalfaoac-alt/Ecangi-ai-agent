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
        } catch (e: Exception) { status("Room initialization failed: ${e.message}") }
    } }

    fun message(value: String) { messageFlow.value = value }
    fun partialVoice(value: String) { partialVoiceFlow.value = value }
    fun finalVoice(value: String) { if (value.isNotBlank()) messageFlow.value = (messageFlow.value.trimEnd() + " " + value.trim()).trim(); partialVoiceFlow.value = "" }
    fun status(value: String) { statusFlow.value = value }
    suspend fun loadChat(id: String) { savedStateHandle["chatId"] = id }
    suspend fun newChat() {
        val item = withContext(Dispatchers.IO) { chat.create() }
        savedStateHandle["chatId"] = item.id
    }

    suspend fun submit(onTask: (PersistentTask, String) -> Unit, key: String) {
        val request = messageFlow.value.trim()
        val id = chatIdFlow.value
        if (busyFlow.value || isLoading.value || request.isBlank() || id.isBlank()) return
        val app = getApplication<Application>()
        val provider = ProviderSettings(app)
        if (key.isBlank()) { status("Configure the selected provider API key in Settings."); return }
        val controls = EngineControls(app)
        if (controls.stopped) { status("AGENT_STOPPED"); return }
        if (!controls.internetAllowed) { status("INTERNET_DISABLED"); return }
        busyFlow.value = true
        try {
            val history = withContext(Dispatchers.IO) { chat.read(id).first() }
            val memory = EmbeddingEngine(app)
            val embeddingKey = runCatching { GroqKeyStore(app, "gemini").read() }.getOrDefault("")
            val registry = AgentToolRegistry(listOf(
                ClockTool(), LocalNotesTool(app), TaskQueryTool(app), ArithmeticTool(),
                SaveMemoryTool(app), ReadMemoryTool(app),
                SystemTool(app, "open_app"), SystemTool(app, "set_alarm"),
                WebSearchTool(EngineKeys.TAVILY_API_KEY, app),
                WebAutomationTool(app), DeepResearchTool(app, EngineKeys.TAVILY_API_KEY),
                CareerAndProjectTool(app, EngineKeys.TAVILY_API_KEY),
                SendSMSTool(app), MakeCallTool(app), ContactsTool(app)
            ))
            val backgroundTools = setOf(
                "send_sms", "make_call", "deep_research", "career_project_research",
                "web_read", "contacts_read", "set_alarm"
            )
            val result = withContext(Dispatchers.IO) {
                AgentReasoningLoop(provider.transport(), registry, null, controls,
                    SovereignDatabase.get(app).dao())
                    .run(key, request, history, deferredTools = backgroundTools)
            }
            val deferred = result.steps.any { it.startsWith("DEFERRED_TOOL:") }
            if (deferred) {
                val task = withContext(Dispatchers.IO) {
                    PersistentTaskEngine(app).enqueueWithMessage(id, request)
                }
                messageFlow.value = ""
                onTask(task, id)
                status("Task queued. Open Tasks to review progress.")
            } else {
                withContext(Dispatchers.IO) {
                    chat.append(id, ChatLine("user", request))
                    chat.append(id, ChatLine("assistant", result.answer))
                }
                messageFlow.value = ""
                if (result.succeeded) {
                    viewModelScope.launch(Dispatchers.IO) {
                        runCatching {
                            memory.remember(id, "user", request, embeddingKey)
                            memory.remember(id, "assistant", result.answer, embeddingKey)
                        }.onFailure { Log.e("IgnacioMemory", "Memory persistence error: " + it.javaClass.simpleName) }
                    }
                }
                status(if (result.succeeded) "" else "Tool execution failed; see response.")
            }
        } catch (e: Exception) {
            // Diagnostic status only: never expose raw HTTP bodies, tokens, or user messages.
            val root = generateSequence(e as Throwable?) { it.cause }.take(8).toList()
            val http = root.filterIsInstance<GroqHttpException>().firstOrNull()
            val providerHttp = root.filterIsInstance<ProviderHttpException>().firstOrNull()
            val diagnostic = when {
                http?.statusCode == 413 || providerHttp?.statusCode == 413 -> "حجم الصورة كبير جداً، تم إرفاق نسخة مضغوطة؛ تعذّر إرسالها، حاول مجدداً"\n                http != null -> "Groq HTTP ${http.statusCode}"
                providerHttp != null -> "${providerHttp.providerName} HTTP ${providerHttp.statusCode}"
                root.any { it is java.net.SocketTimeoutException } -> "Network timeout"
                root.any { it is java.net.UnknownHostException } -> "DNS unavailable"
                else -> "Connection failure (${e.javaClass.simpleName})"
            }
            Log.e("IgnacioChat", "Request failed: " + diagnostic)
            status(diagnostic + " — يرجى المحاولة لاحقاً")
        } finally { busyFlow.value = false }
    }
}
