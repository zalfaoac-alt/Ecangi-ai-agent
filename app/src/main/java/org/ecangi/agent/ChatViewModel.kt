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
import java.util.concurrent.atomic.AtomicBoolean

data class ChatUiState(
    val message: String = "",
    val currentChatId: String = "",
    val lines: List<ChatLine> = emptyList(),
    val conversations: List<Conversation> = emptyList(),
    val status: String = "",
    val busy: Boolean = false,
    val isLoading: Boolean = false
)

class ChatViewModel @JvmOverloads constructor(
    app: Application,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val chatRepo: RoomChatRepository = RoomChatRepository(app),
    private val taskEngine: PersistentTaskEngine = PersistentTaskEngine(app),
    private val providerReady: (() -> Boolean)? = null,
    private val executeChat: (suspend (String, List<ChatLine>) -> AgentResult)? = null
) : AndroidViewModel(app) {
    private val chat = chatRepo
    private val messageFlow = MutableStateFlow("")
    private val chatIdFlow = savedStateHandle.getStateFlow("chatId", "")
    private val partialVoiceFlow = MutableStateFlow("")
    val partialVoice: StateFlow<String> = partialVoiceFlow
    private val statusFlow = MutableStateFlow("")
    private val busyFlow = MutableStateFlow(false)
    private val submissionLock = AtomicBoolean(false)
    val isLoading = MutableStateFlow(false)

    private val conversationsFlow = chat.list()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val linesFlow = chatIdFlow.flatMapLatest { id ->
        if (id.isBlank()) flowOf(emptyList()) else chat.read(id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val pendingTasks = taskEngine.list()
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
        } catch (e: Exception) { status("Room initialization failed: ${SecretRedactor.sanitizeErrorMessage(e.message.orEmpty())}") }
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
        if (isLoading.value || request.isBlank() || id.isBlank()) return
        if (!submissionLock.compareAndSet(false, true)) return
        try {
        val app = getApplication<Application>()
        val provider = ProviderSettings(app)
        val eligibleProviderKeys = listOf("deepseek").mapNotNull { name ->
            runCatching {
                if (provider.enabled(name) && GroqKeyStore(app, name).read().isNotBlank() &&
                    (name != "cloudflare" || CloudflareAccountSettings(app).accountId().isNotBlank())) name else null
            }.getOrNull()
        }
        val availableProviderKey = if (executeChat != null && providerReady != null) providerReady.invoke() else eligibleProviderKeys.isNotEmpty() && (providerReady?.invoke() ?: true)
        if (!availableProviderKey) {
            status("Configure the DeepSeek API key in Settings.")
            return
        }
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
                WebSearchTool(provider.tavilyKey(), app),
                WebAutomationTool(app), DeepResearchTool(app, provider.tavilyKey()),
                CareerAndProjectTool(app, provider.tavilyKey()),
                SendSMSTool(app), MakeCallTool(app), ContactsTool(app)
            ))
            val backgroundTools = setOf(
                "send_sms", "make_call", "deep_research", "career_project_research",
                "web_read", "contacts_read", "set_alarm"
            )
            val result = withContext(Dispatchers.IO) {
                if (executeChat != null) executeChat.invoke(request, history)
                else AgentRuntime(provider.transport(), registry, context = app)
                    .execute(if (key.isNotBlank()) key else GroqKeyStore(app, eligibleProviderKeys.first()).read(), request, history, deferredTools = if (FastPathPolicy.eligible(request, null, emptySet())) emptySet() else backgroundTools)
            }
            val deferred = result.steps.any { it.startsWith("DEFERRED_TOOL:") }
            if (deferred) {
                val task = withContext(Dispatchers.IO) {
                    taskEngine.enqueueWithMessage(id, request)
                }
                messageFlow.value = ""
                onTask(task, id)
                status("Task queued. Open Tasks to review progress.")
            } else {
                withContext(Dispatchers.IO) {
                    chat.append(id, ChatLine("user", request))
                    chat.append(id, ChatLine("assistant", result.answer))
                    if (result.succeeded) {
                        LongTermMemory(SovereignDatabase.get(app).dao()).remember(
                            request, result.answer, id)
                    }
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
                status(if (result.succeeded) SmartRouter.currentProvider()?.let { "تم استخدام $it بنجاح" }.orEmpty() else if (result.answer.startsWith("Invalid JSON from model:")) result.answer else "Tool execution failed; see response.")
            }
        } catch (e: Exception) {
            val causes = generateSequence(e as Throwable?) { it.cause }.take(8).toList()
            val http = causes.filterIsInstance<GroqHttpException>().firstOrNull()
            val providerHttp = causes.filterIsInstance<ProviderHttpException>().firstOrNull()
            val diagnostic = when {
                http != null -> "Groq HTTP ${http.statusCode}"
                providerHttp != null -> "${providerHttp.providerName} HTTP ${providerHttp.statusCode}"
                causes.any { it is java.net.SocketTimeoutException } -> "SocketTimeoutException: Network timeout"
                causes.any { it is java.net.UnknownHostException } -> "UnknownHostException: DNS unavailable"
                causes.any { it is javax.net.ssl.SSLException } -> "SSLException: TLS failed"
                causes.any { it is java.net.ConnectException } -> "ConnectException: Connection refused"
                causes.any { it is java.io.IOException } -> "IOException: Network request failed"
                else -> e.javaClass.simpleName + ": " +
                    (if (e is IllegalStateException || e is IllegalArgumentException)
                        e.message.orEmpty().take(160).replace(Regex("(?i)sk-[a-z0-9_-]{8,}"), "[REDACTED]")
                     else "Unexpected error")
            }
            Log.e("IgnacioChat", "Request failed: $diagnostic")
            status(if (causes.any { it is ProviderBadRequestException }) "DeepSeek rejected the request format (HTTP 400); check agent request construction." else if (causes.any { it is AllProvidersUnavailableException || it is ProviderHttpException || it is java.io.IOException }) "تعذر الاتصال بمزود DeepSeek. يرجى التحقق من مفتاح API أو حالة الشبكة" else "خطأ: ${SecretRedactor.sanitizeErrorMessage(diagnostic)}")
        } finally { busyFlow.value = false }
        } finally { submissionLock.set(false) }
    }
}
