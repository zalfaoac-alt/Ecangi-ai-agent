package org.ecangi.agent

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.lifecycle.lifecycleScope

data class ChatLine(val role: String, val content: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch(Dispatchers.IO) {
        val chatRepo = RoomChatRepository(applicationContext)
        val taskEngine = PersistentTaskEngine(applicationContext)
        val providerSettings = ProviderSettings(applicationContext)
        val backupTool = DataExportImportTool(applicationContext)
        taskEngine.recoverInterrupted()

        withContext(Dispatchers.Main) {
        setContent {
            IgnacioTheme {
                val approvals: MainViewModel = viewModel()
                val pendingApproval by approvals.approvalRequest.collectAsState()
                ApprovalDialog(pendingApproval) { id, approved -> approvals.respond(id, approved) }

                var page by rememberSaveable { mutableStateOf("Chat") }
                var provider by remember { mutableStateOf(providerSettings.selected()) }
                var locale by rememberSaveable { mutableStateOf("en-US") }
                var message by rememberSaveable { mutableStateOf("") }
                var currentChatId by rememberSaveable { mutableStateOf("") }
                var status by remember { mutableStateOf("") }
                var busy by remember { mutableStateOf(false) }
                val conversations = remember { mutableStateListOf<Conversation>() }
                val lines = remember { mutableStateListOf<ChatLine>() }
                val tasks = remember { mutableStateListOf<PersistentTask>() }
                val scroll = rememberLazyListState()
                val drawer = rememberDrawerState(DrawerValue.Closed)
                val scope = rememberCoroutineScope()
                val keyboard = LocalSoftwareKeyboardController.current

                fun refreshTasks() {
                    tasks.clear()
                    tasks.addAll(taskEngine.list())
                }
                fun loadChat(id: String) {
                    currentChatId = id
                    lines.clear()
                    lines.addAll(chatRepo.read(id))
                }
                fun refreshChats() {
                    conversations.clear()
                    conversations.addAll(chatRepo.list())
                }
                fun startTask(task: PersistentTask) {
                    runCatching {
                        ContextCompat.startForegroundService(
                            this@MainActivity,
                            Intent(this@MainActivity, AgentForegroundService::class.java).apply {
                                action = AgentForegroundService.ACTION_RUN
                                putExtra(AgentForegroundService.EXTRA_TASK_ID, task.id)
                                putExtra(AgentForegroundService.EXTRA_CHAT_ID, currentChatId)
                            }
                        )
                    }.onFailure { status = "Could not start task: ${it.message}" }
                    refreshTasks()
                }
                fun submit() {
                    if (message.isBlank() || busy) return
                    val key = runCatching { providerSettings.key(applicationContext) }
                        .getOrDefault("")
                    if (key.isBlank()) {
                        status = "Configure your $provider API key in Settings."
                        return
                    }
                    busy = true
                    runCatching {
                        val request = message.trim()
                        val task = taskEngine.enqueue(request)
                        chatRepo.append(currentChatId, ChatLine("user", request))
                        lines.add(ChatLine("user", request))
                        message = ""
                        refreshChats()
                        refreshTasks()
                        startTask(task)
                        status = "Task queued. Open Tasks to review progress."
                    }.onFailure { status = "Could not save task: ${it.message}" }
                    busy = false
                }

                LaunchedEffect(Unit) {
                    runCatching {
                        refreshChats()
                        val first = conversations.firstOrNull() ?: chatRepo.create()
                        refreshChats()
                        loadChat(first.id)
                        refreshTasks()
                    }.onFailure { status = "Room initialization failed: ${it.message}" }
                }
                LaunchedEffect(lines.size) {
                    if (lines.isNotEmpty()) scroll.animateScrollToItem(lines.lastIndex)
                }
                val voice = remember {
                    ContinuousVoiceRecognizer(applicationContext,
                        onText = { segment ->
                            message = (message.trimEnd() + " " + segment.trim()).trim()
                        },
                        onFailure = { status = it })
                }
                val voiceState by voice.state.collectAsState()
                val partialVoice by voice.partial.collectAsState()
                BackHandler(enabled = page != "Chat") { page = "Chat" }
                DisposableEffect(voice) { onDispose { voice.stop() } }
                val micPermission = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { allowed ->
                    if (allowed) voice.start(locale) else status = "Microphone permission denied"
                }
                var backupStatus by remember { mutableStateOf("") }
                val export = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/json")
                ) { uri ->
                    if (uri != null) runCatching { backupTool.export(uri) }
                        .onSuccess { backupStatus = it }
                        .onFailure { backupStatus = "Export failed: ${it.message}" }
                }
                val import = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) runCatching { backupTool.import(uri) }
                        .onSuccess {
                            backupStatus = it
                            refreshChats()
                            refreshTasks()
                            conversations.firstOrNull()?.let { c -> loadChat(c.id) }
                        }.onFailure { backupStatus = "Import failed: ${it.message}" }
                }

                ModalNavigationDrawer(
                    drawerState = drawer,
                    drawerContent = {
                        ModalDrawerSheet {
                            Text("Ignacio AI agent",
                                modifier = Modifier.padding(20.dp),
                                style = MaterialTheme.typography.titleLarge)
                            listOf("Chat", "Conversations", "Tasks", "Settings").forEach { target ->
                                NavigationDrawerItem(
                                    label = { Text(target) },
                                    selected = page == target,
                                    onClick = {
                                        page = target
                                        if (target == "Tasks") refreshTasks()
                                        drawer.let { scope.launch { it.close() } }
                                    },
                                    modifier = Modifier.padding(horizontal = 12.dp)
                                )
                            }
                        }
                    }
                ) {
                    Scaffold(
                        topBar = {
                            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(onClick = { scope.launch { drawer.open() } }) {
                                    Text("☰")
                                }
                                Text("Ignacio AI agent", color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.titleLarge)
                                TextButton(onClick = { page = "Tasks"; refreshTasks() }) {
                                    Text("Tasks")
                                }
                            }
                        },
                        bottomBar = {
                            if (page == "Chat") {
                                Column(Modifier.navigationBarsPadding().imePadding().padding(12.dp)) {
                                    if (status.isNotBlank()) {
                                        Text(status, style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary)
                                    }
                                    OutlinedTextField(
                                        value = if (partialVoice.isNotBlank()) (message.trimEnd() + " " + partialVoice).trim() else message,
                                        onValueChange = { message = it },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp, max = 130.dp),
                                        label = { Text("Message") },
                                        maxLines = 4,
                                        shape = RoundedCornerShape(18.dp),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                        keyboardActions = KeyboardActions(onSend = { submit() })
                                    )
                                    Row(Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween) {
                                        TextButton(onClick = { page = "Settings" }) {
                                            Text(locale.substringBefore("-").uppercase())
                                        }
                                        TextButton(onClick = {
                                            keyboard?.hide()
                                            if (voiceState != VoiceState.IDLE) voice.stop()
                                            else if (ContextCompat.checkSelfPermission(
                                                    this@MainActivity, Manifest.permission.RECORD_AUDIO
                                                ) == PackageManager.PERMISSION_GRANTED) voice.start(locale)
                                            else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                                        }) {
                                            Text(if (voiceState == VoiceState.IDLE) "🎤 Voice" else "■ Stop")
                                        }
                                        Button(onClick = { submit() },
                                            enabled = message.isNotBlank() && !busy &&
                                                voiceState == VoiceState.IDLE) {
                                            Text("Send")
                                        }
                                    }
                                }
                            }
                        }
                    ) { padding ->
                        when (page) {
                            "Settings" -> Box(Modifier.fillMaxSize().padding(padding)) {
                                SettingsScreen(
                                    provider = provider,
                                    onProviderSelected = { choice ->
                                        providerSettings.select(choice)
                                        provider = choice
                                        status = ""
                                    },
                                    language = locale,
                                    onLanguageSelected = { locale = it },
                                    onSaveKey = { key ->
                                        runCatching {
                                            GroqKeyStore(applicationContext, provider).save(key)
                                            check(GroqKeyStore(applicationContext, provider).read() == key)
                                            backupStatus = "$provider key saved"
                                        }.onFailure { backupStatus = "Key save failed: ${it.message}" }
                                    },
                                    onExport = { export.launch("Ignacio-AI-backup.json") },
                                    onImport = { import.launch(arrayOf("application/json", "*/*")) },
                                    status = backupStatus
                                )
                            }
                            "Conversations" -> LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                                item {
                                    Button(onClick = {
                                        val newChat = chatRepo.create()
                                        refreshChats()
                                        loadChat(newChat.id)
                                        page = "Chat"
                                    }) { Text("+ New conversation") }
                                }
                                items(conversations.toList(), key = { it.id }) { chat ->
                                    TextButton(onClick = { loadChat(chat.id); page = "Chat" }) {
                                        Text(chat.title)
                                    }
                                }
                            }
                            "Tasks" -> LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                                item { Text("Persistent tasks", style = MaterialTheme.typography.titleLarge) }
                                items(tasks.toList().reversed(), key = { it.id }) { task ->
                                    Column {
                                        Text("${task.state}: ${task.request.take(120)}")
                                        if (task.state == TaskState.QUEUED) {
                                            TextButton(onClick = { startTask(task) }) { Text("Run") }
                                        }
                                        HorizontalDivider()
                                    }
                                }
                            }
                            else -> LazyColumn(
                                state = scroll,
                                modifier = Modifier.fillMaxSize().padding(padding)
                                    .background(Brush.linearGradient(listOf(IgnacioBlue.copy(alpha = 0.14f), IgnacioPurple.copy(alpha = 0.16f), IgnacioLightBlue.copy(alpha = 0.34f))))
                                    .padding(horizontal = 16.dp),
                                contentPadding = PaddingValues(vertical = 14.dp)
                            ) {
                                if (lines.isEmpty()) item {
                                    Text("How can I help you?",
                                        style = MaterialTheme.typography.headlineMedium,
                                        modifier = Modifier.padding(top = 48.dp))
                                }
                                items(lines.toList()) { line ->
                                    Text(if (line.role == "user") "You" else "Ignacio",
                                        color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.labelMedium)
                                    Surface(
                                        shape = RoundedCornerShape(24.dp),
                                        color = if (line.role == "user") IgnacioUserBubble else IgnacioAgentBubble
                                    ) {
                                        Text(line.content, color = androidx.compose.ui.graphics.Color.White, modifier = Modifier.padding(14.dp))
                                    }
                                    Spacer(Modifier.height(12.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        }
        }
    }
}
