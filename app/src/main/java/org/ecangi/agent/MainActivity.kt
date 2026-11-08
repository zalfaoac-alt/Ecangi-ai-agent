package org.ecangi.agent

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch

data class ChatLine(val role: String, val content: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            IgnacioTheme {
                val vm: ChatViewModel = viewModel()
                val ui by vm.state.collectAsStateWithLifecycle()
                val settingsVm: SettingsViewModel = viewModel()
                val settings by settingsVm.state.collectAsStateWithLifecycle()
                val tasksVm: TasksViewModel = viewModel()
                val tasks by tasksVm.tasks.collectAsStateWithLifecycle()
                val approvals: MainViewModel = viewModel()
                val pendingApproval by approvals.approvalRequest.collectAsStateWithLifecycle()
                ApprovalDialog(pendingApproval) { id, approved -> approvals.respond(id, approved) }

                val nav = rememberNavController()
                val backEntry by nav.currentBackStackEntryAsState()
                val page = backEntry?.destination?.route ?: "Chat"
                val scope = rememberCoroutineScope()
                val drawer = rememberDrawerState(DrawerValue.Closed)
                val keyboard = LocalSoftwareKeyboardController.current
                val scroll = rememberLazyListState()
                val locale = settings.language
                val provider = settings.provider
                var backupStatus by remember { mutableStateOf("") }
                fun go(target: String) {
                    if (page != target) nav.navigate(target) {
                        launchSingleTop = true
                        popUpTo("Chat") { saveState = true }
                        restoreState = true
                    }
                }
                fun startTask(task: PersistentTask, chatId: String) {
                    runCatching {
                        ContextCompat.startForegroundService(this@MainActivity,
                            Intent(this@MainActivity, AgentForegroundService::class.java).apply {
                                action = AgentForegroundService.ACTION_RUN
                                putExtra(AgentForegroundService.EXTRA_TASK_ID, task.id)
                                putExtra(AgentForegroundService.EXTRA_CHAT_ID, chatId)
                            })
                    }.onFailure { vm.status("Could not start task: ${it.message}") }
                }
                fun submit() {
                    val key = ProviderSettings(applicationContext).key(applicationContext)
                    scope.launch { vm.submit(::startTask, key) }
                }
                val voice = remember {
                    ContinuousVoiceRecognizer(applicationContext,
                        onText = { segment ->
                            vm.finalVoice(segment)
                        },
                        onFailure = { vm.status(it) })
                }
                val voiceState by voice.state.collectAsStateWithLifecycle()
                val voiceVolume by voice.volume.collectAsStateWithLifecycle()
                DisposableEffect(voice, page) {
                    if (page != "Chat") voice.stop()
                    onDispose { voice.stop() }
                }
                val micPermission = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { allowed ->
                    if (allowed) voice.start(locale) else vm.status("Microphone permission denied")
                }
                val backupTool = remember { DataExportImportTool(applicationContext) }
                val export = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/json")
                ) { uri ->
                    if (uri != null) scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { backupTool.export(uri) }
                            .onSuccess { backupStatus = it }
                            .onFailure { backupStatus = "Export failed: ${it.message}" }
                    }
                }
                val import = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { backupTool.import(uri) }
                            .onSuccess {
                                backupStatus = it
                                Unit
                            }.onFailure { backupStatus = "Import failed: ${it.message}" }
                    }
                }
                LaunchedEffect(ui.lines.size) {
                    if (ui.lines.isNotEmpty()) scroll.animateScrollToItem(ui.lines.lastIndex)
                }
                ModalNavigationDrawer(
                    drawerState = drawer,
                    drawerContent = {
                        ModalDrawerSheet {
                            Text("Ignacio AI agent", Modifier.padding(20.dp),
                                style = MaterialTheme.typography.titleLarge)
                            listOf("Chat", "Conversations", "Tasks", "Settings").forEach { target ->
                                NavigationDrawerItem(
                                    label = { Text(target) },
                                    selected = page == target,
                                    onClick = {
                                        go(target)
                                        scope.launch { drawer.close() }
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
                                TextButton(onClick = { scope.launch { drawer.open() } }) { Text("☰") }
                                Text("Ignacio AI agent", color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.titleLarge)
                                TextButton(onClick = { go("Tasks") }) {
                                    Text("Tasks")
                                }
                            }
                        },
                        bottomBar = {
                            if (page == "Chat") {
                                Column(Modifier.navigationBarsPadding().imePadding().padding(12.dp)) {
                                    if (ui.status.isNotBlank()) Text(ui.status,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary)
                                    VoiceMessageField(vm, ui.message, voice, onSubmit = { submit() })
                                    if (voiceState != VoiceState.IDLE) {
                                        Text("Microphone level", style = MaterialTheme.typography.labelSmall)
                                        LinearProgressIndicator(progress = { voiceVolume }, modifier = Modifier.fillMaxWidth().height(8.dp))
                                    }
                                    Row(Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween) {
                                        TextButton(onClick = { go("Settings") }) {
                                            Text(locale.substringBefore("-").uppercase())
                                        }
                                        TextButton(onClick = {
                                            keyboard?.hide()
                                            if (voiceState != VoiceState.IDLE) voice.stop()
                                            else if (ContextCompat.checkSelfPermission(
                                                    this@MainActivity, Manifest.permission.RECORD_AUDIO
                                                ) == PackageManager.PERMISSION_GRANTED) voice.start(locale)
                                            else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                                        }) { Text(if (voiceState == VoiceState.IDLE) "🎤 Voice" else "■ Stop") }
                                        Button(onClick = { submit() },
                                            enabled = ui.message.isNotBlank() && !ui.busy &&
                                                voiceState == VoiceState.IDLE) { Text("Send") }
                                    }
                                }
                            }
                        }
                    ) { padding ->
                        NavHost(navController = nav, startDestination = "Chat",
                            modifier = Modifier.fillMaxSize().padding(padding)) {
                            composable("Settings") {
                                SettingsScreen(
                                    provider = provider,
                                    onProviderSelected = {
                                        settingsVm.selectProvider(it)
                                        vm.status("")
                                    },
                                    language = locale,
                                    onLanguageSelected = { settingsVm.selectLanguage(it) },
                                    onSaveKey = { key ->
                                        runCatching { settingsVm.saveKey(key) }
                                            .onFailure { settingsVm.status("Key save failed: ${it.message}") }
                                    },
                                    onExport = { export.launch("Ignacio-AI-backup.json") },
                                    onImport = { import.launch(arrayOf("application/json", "*/*")) },
                                    status = if (backupStatus.isNotBlank()) backupStatus else settings.status
                                )
                            }
                            composable("Conversations") {
                                LazyColumn(Modifier.fillMaxSize().padding(16.dp)) {
                                    item {
                                        Button(onClick = { scope.launch { vm.newChat(); go("Chat") } }) {
                                            Text("+ New conversation")
                                        }
                                    }
                                    items(ui.conversations, key = { it.id }) { chat ->
                                        TextButton(onClick = {
                                            scope.launch { vm.loadChat(chat.id); go("Chat") }
                                        }) { Text(chat.title) }
                                    }
                                }
                            }
                            composable("Tasks") {
                                LazyColumn(Modifier.fillMaxSize().padding(16.dp)) {
                                    item { Text("Persistent tasks", style = MaterialTheme.typography.titleLarge) }
                                    items(tasks.asReversed(), key = { it.id }) { task ->
                                        Column {
                                            Text("${task.state}: ${task.request.take(120)}")
                                            if (task.state == TaskState.QUEUED) {
                                                TextButton(onClick = {
                                                    startTask(task, ui.currentChatId)
                                                }) { Text("Run") }
                                            }
                                            HorizontalDivider()
                                        }
                                    }
                                }
                            }
                            composable("Chat") {
                                LazyColumn(state = scroll,
                                    modifier = Modifier.fillMaxSize()
                                        .background(Brush.linearGradient(listOf(
                                            IgnacioBlue.copy(alpha = 0.14f),
                                            IgnacioPurple.copy(alpha = 0.16f),
                                            IgnacioLightBlue.copy(alpha = 0.34f))))
                                        .padding(horizontal = 16.dp),
                                    contentPadding = PaddingValues(vertical = 14.dp)) {
                                    if (ui.lines.isEmpty()) item {
                                        Text("How can I help you?",
                                            style = MaterialTheme.typography.headlineMedium,
                                            modifier = Modifier.padding(top = 48.dp))
                                    }
                                    items(ui.lines) { line ->
                                        Text(if (line.role == "user") "You" else "Ignacio",
                                            color = MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.labelMedium)
                                        Surface(shape = RoundedCornerShape(24.dp),
                                            color = if (line.role == "user")
                                                IgnacioUserBubble else IgnacioAgentBubble) {
                                            val cleanContent = if (line.role == "assistant") line.content.replace(Regex("^Task [a-fA-F0-9]+:\\s*"), "") else line.content
                                            Text(cleanContent, color = Color.White,
                                                modifier = Modifier.padding(14.dp))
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

@Composable
private fun VoiceMessageField(
    vm: ChatViewModel,
    message: String,
    voice: ContinuousVoiceRecognizer,
    onSubmit: () -> Unit
) {
    val recognizerPartial by voice.partial.collectAsStateWithLifecycle()
    LaunchedEffect(recognizerPartial) { vm.partialVoice(recognizerPartial) }
    val partial by vm.partialVoice.collectAsStateWithLifecycle()
    val display = if (partial.isBlank()) message else (message.trimEnd() + " " + partial).trim()
    OutlinedTextField(
        value = display,
        onValueChange = { vm.message(it) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp, max = 130.dp),
        label = { Text("Message") },
        maxLines = 4,
        shape = RoundedCornerShape(18.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { onSubmit() })
    )
}
