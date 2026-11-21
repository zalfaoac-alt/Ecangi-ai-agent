package org.ecangi.agent.cleanv2
import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.cleanv2.components.*
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.tools.*
import java.io.File
import java.util.UUID
class CleanChatActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(applicationContext) }
        setContent { MaterialTheme { CleanChatScreen() } }
    }
}
@Composable
fun CleanChatScreen() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val scroll = rememberLazyListState()
    val initialSessions = remember(context) { ChatHistoryManager.loadSessions(context) }
    var sessions by remember(context) { mutableStateOf(initialSessions) }
    var currentSessionId by remember(context) { mutableStateOf(
        initialSessions.firstOrNull()?.id ?: UUID.randomUUID().toString()) }
    var messages by remember(context) { mutableStateOf(
        initialSessions.firstOrNull()?.messages ?: emptyList<ChatMessage>()) }
    var input by remember { mutableStateOf("") }
    var selectedAttachment by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var runningJob by remember { mutableStateOf<Job?>(null) }
    val sourceFlow = remember { AnswerSourceFlow() }
    val sourceLines = remember { mutableStateMapOf<ChatMessage, List<AnswerSourceFlow.Line>>() }
    var error by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var showMemory by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var keyDraft by remember { mutableStateOf("") }
    var keyPresent by remember { mutableStateOf(false) }
    var settingsError by remember { mutableStateOf("") }
    var exportFile by remember { mutableStateOf<File?>(null) }
    val keyStore = remember(context) { GroqKeyStore(context, "deepseek") }
    val approvals = remember { SessionToolApproval() }
    val pending by approvals.pending.collectAsState()
    val memory = remember(context) { MemoryProvider.getOrInit {
        File(context.filesDir, "sovereign_memory.json") } }
    val ttsManager = remember(context) { TtsManager(context) }
    DisposableEffect(ttsManager) { onDispose { ttsManager.shutdown() } }
    fun upsertMessages(next: List<ChatMessage>): List<ChatSession> {
        messages = next
        val session = ChatSession(currentSessionId, ChatHistoryManager.titleFor(next),
            next, System.currentTimeMillis())
        sessions = ChatHistoryManager.upsert(sessions, session)
        return sessions
    }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            try {
                val source = exportFile ?: throw IllegalStateException("No file selected")
                val root = File(context.filesDir, "agent_outputs").canonicalFile
                check(source.canonicalFile.parentFile == root && source.isFile)
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    source.inputStream().use { stream -> stream.copyTo(output) }
                } ?: throw IllegalStateException("Cannot write export")
                error = "Exported " + source.name
            } catch (e: Exception) {
                error = "Export failed: " + e.javaClass.simpleName
            }
        }
        exportFile = null
    }
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) scope.launch {
            val name = withContext(Dispatchers.IO) {
                FilePickerHelper.copyUriToDocuments(context, uri)
            }
            if (name != null) { selectedAttachment = name; input = if (FilePickerHelper.isImage(name)) "حلّل الصورة: $name" else "اقرأ الملف: $name" }
            else error = "File import failed"
        }
    }
    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = VoiceHelper.extractSpeechResult(result.data)
            if (!spoken.isNullOrBlank()) input = spoken
        }
    }
    fun sendMessage() {
        val prompt = input.trim()
        if (prompt.isEmpty() || busy) return
        val previous = messages.takeLast(10)
        val attachment = selectedAttachment
        selectedAttachment = null
        input = ""
        error = ""
        busy = true
        val sessionId = currentSessionId
        val firstSnapshot = upsertMessages((messages + ChatMessage("user", prompt)).takeLast(40))
        runningJob = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    ChatHistoryManager.saveSessions(context, firstSnapshot)
                }
                val response = withContext(Dispatchers.IO) {
                    val arithmetic = ArithmeticNativeTool()
                    val web = WebSearchNativeTool()
                    val read = ReadFileNativeTool(context)
                    val save = SaveToFileNativeTool(context)
                    val remember = RememberNativeTool(memory)
                    val recall = RecallNativeTool(memory)
                    val forget = ForgetNativeTool(memory)
                    val readDoc = ReadDocumentNativeTool(
                        File(context.filesDir, "documents").also { it.mkdirs() }
                    )
                    val clock = ClockNativeTool()
                    val readWeb = ReadWebPageNativeTool(SourceLedger(context.filesDir))
                    NativeToolOrchestrator(
                        DeepSeekNativeProvider({ keyStore.read() }),
                        listOf(arithmetic, web, readWeb, read, save, remember, recall, forget, readDoc, clock),
                        mapOf(
                            arithmetic.definition.name to ToolPermission.READ_ONLY,
                            web.definition.name to ToolPermission.READ_ONLY,
                            read.definition.name to ToolPermission.READ_ONLY,
                            save.definition.name to ToolPermission.APPROVAL_REQUIRED,
                            remember.definition.name to ToolPermission.READ_ONLY,
                            recall.definition.name to ToolPermission.READ_ONLY,
                            forget.definition.name to ToolPermission.APPROVAL_REQUIRED,
                            readDoc.definition.name to ToolPermission.READ_ONLY,
                            clock.definition.name to ToolPermission.READ_ONLY,
                            readWeb.definition.name to ToolPermission.READ_ONLY
                        ),
                        approvals
                    ).run(FilePickerHelper.preparePrompt(context, prompt, attachment), previous.map { it.role to it.content })
                }
                val examined = withContext(Dispatchers.Default) {
                    val sources = sourceFlow.sessionSources(response.toolResults)
                    sourceFlow.evaluate(response.text, sources) { coroutineContext.ensureActive() }
                }
                check(currentSessionId == sessionId) { "Session changed during request" }
                val assistant = ChatMessage("assistant", response.text)
                sourceLines[assistant] = examined
                val finalSnapshot = upsertMessages((messages + assistant).takeLast(40))
                withContext(Dispatchers.IO) { ChatHistoryManager.saveSessions(context, finalSnapshot) }
            } catch (e: CancellationException) {
                error = "تم إيقاف الطلب"
            } catch (e: Exception) {
                if (attachment != null) { selectedAttachment = attachment; input = prompt }
                error = when {
                    e.message?.contains("API key missing") == true ->
                        "Set your DeepSeek API key in Settings."
                    e.message?.contains("HTTP 401") == true ->
                        "DeepSeek rejected the API key (401)."
                    else -> "Request failed: " + (e.message ?: e.javaClass.simpleName).take(140)
                }
            } finally {
                runningJob = null
                busy = false
            }
        }
    }
    LaunchedEffect(currentSessionId, messages.size, busy) {
        val total = messages.size + if (busy) 1 else 0
        if (total > 0) scroll.animateScrollToItem(total - 1)
    }
    Scaffold(
        topBar = {
            ChatTopBar(
                onShowHistory = { if (!busy) showHistory = true },
                onNewChat = {
                    if (!busy) {
                        currentSessionId = UUID.randomUUID().toString()
                        messages = emptyList()
                        sourceLines.clear()
                        input = ""
                        selectedAttachment = null
                        error = ""
                    }
                },
                onShowMemory = { showMemory = true },
                onShowSettings = {
                    settingsError = ""
                    keyDraft = ""
                    keyPresent = try { keyStore.read().isNotBlank() }
                        catch (_: Exception) {
                            settingsError = "Secure storage unavailable"
                            false
                        }
                    showSettings = true
                },
                busy = busy
            )
        },
        bottomBar = {
            Column {
                if (error.isNotBlank()) Text(error,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 12.dp))
                File(context.filesDir, "agent_outputs").listFiles()
                    ?.filter { it.isFile && it.extension == "txt" }
                    ?.sortedByDescending { it.lastModified() }
                    ?.take(2)
                    ?.forEach { file ->
                        TextButton(onClick = {
                            exportFile = file
                            exportLauncher.launch(file.name)
                        }) { Text("Export " + file.name) }
                    }
                ChatInputBar(
                    input = input,
                    onInputChange = { input = it },
                    busy = busy,
                    onSend = { sendMessage() },
                    onStop = { runningJob?.cancel() },
                    onAttach = { fileLauncher.launch("*/*") },
                    onVoice = {
                        try { voiceLauncher.launch(VoiceHelper.createSpeechIntent()) }
                        catch (_: Exception) { error = "Voice input is unavailable." }
                    }
                )
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (messages.isEmpty() && !busy) ChatEmptyState()
            else LazyColumn(
                state = scroll,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(messages) { msg ->
                    ChatMessageItem(msg, onSpeak = { ttsManager.speak(it) },
                        sourceLines = if (msg.role == "assistant")
                            sourceLines[msg] ?: sourceFlow.evaluate(msg.content, emptyMap())
                        else null)
                }
                if (busy) item { Text("Thinking...", color = MaterialTheme.colorScheme.primary) }
            }
        }
    }
    if (showHistory) HistoryDialog(
        sessions = sessions,
        onSelect = { chosen ->
            if (!busy) {
                currentSessionId = chosen.id
                messages = chosen.messages
                sourceLines.clear()
                input = ""
                selectedAttachment = null
                error = ""
                showHistory = false
            }
        },
        onDismiss = { showHistory = false }
    )
    pending?.let { request ->
        ToolApprovalDialog(request) { id, allowed -> approvals.decide(id, allowed) }
    }
    if (showMemory) MemoryDialog(memory, SourceLedger(context.filesDir), onDismiss = { showMemory = false })
    if (showSettings) ChatSettingsDialog(
        keyPresent = keyPresent,
        keyDraft = keyDraft,
        settingsError = settingsError,
        onDraftChange = { keyDraft = it },
        onSave = {
            if (keyDraft.isBlank()) settingsError = "Enter a key."
            else try {
                val value = keyDraft.trim()
                keyStore.save(value)
                check(keyStore.read() == value)
                keyDraft = ""
                showSettings = false
            } catch (e: Exception) {
                settingsError = "Secure key save failed: " + e.javaClass.simpleName
            }
        },
        onDismiss = { showSettings = false }
    )
}
