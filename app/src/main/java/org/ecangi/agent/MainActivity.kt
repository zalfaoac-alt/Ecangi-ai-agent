package org.ecangi.agent

import android.content.Intent
import androidx.lifecycle.viewmodel.compose.viewModel
import android.app.Activity
import android.content.ActivityNotFoundException
import android.os.Bundle
import android.speech.RecognizerIntent
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.rememberDrawerState
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

data class ChatLine(val role: String, val content: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val backupTool = DataExportImportTool(applicationContext)
        val taskEngine = PersistentTaskEngine(applicationContext)
        val chatStore = ConversationStore(applicationContext)
        val documentLibrary = DocumentLibrary(applicationContext)
        val providerSettings = ProviderSettings(applicationContext)
        val groqKeyStore = GroqKeyStore(applicationContext)
        taskEngine.recoverInterrupted()
        val startupKeyResult = runCatching { groqKeyStore.read() }
        val startupKey = startupKeyResult.getOrDefault("")

        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF2458A5), secondary = Color(0xFF4D77B4), surface = Color(0xFFF7FAFF), background = Color(0xFFF5F8FF)), shapes = Shapes(medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp))) {
                val approvalViewModel: MainViewModel = viewModel()
                val approvalRequest by approvalViewModel.approvalRequest.collectAsState()
                ApprovalDialog(approvalRequest) { id, approved -> approvalViewModel.respond(id, approved) }
                var backupStatus by remember { mutableStateOf("") }
                val exportLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/json")
                ) { uri -> if (uri != null) {
                    runCatching { backupTool.export(uri) }.onSuccess { backupStatus = it }
                        .onFailure { backupStatus = "Export failed: ${it.message}" }
                } }
                val importLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri -> if (uri != null) {
                    runCatching { backupTool.import(uri) }.onSuccess { backupStatus = it }
                        .onFailure { backupStatus = "Import failed: ${it.message}" }
                } }
                var selectedProvider by remember { mutableStateOf(providerSettings.selected()) }
                var apiKey by remember { mutableStateOf(runCatching { GroqKeyStore(applicationContext, selectedProvider).read() }.getOrDefault("")) }
                var keyDraft by remember { mutableStateOf("") }
                var voiceLocale by remember { mutableStateOf("en-US") }
                val keyboardController = LocalSoftwareKeyboardController.current
                var keyStatus by remember { mutableStateOf("") }
                var showKeyEditor by remember { mutableStateOf(false) }
                var keyLoaded by remember { mutableStateOf(apiKey.isNotBlank()) }
                var keyCheckComplete by remember { mutableStateOf(true) }
                var input by remember { mutableStateOf("") }
                var busy by remember { mutableStateOf(false) }
                var error by remember { mutableStateOf("") }
                var showTasks by remember { mutableStateOf(false) }
                var showSettings by remember { mutableStateOf(false) }
                var showConversations by remember { mutableStateOf(false) }
                var showDocuments by remember { mutableStateOf(false) }
                var currentChatId by remember { mutableStateOf("") }
                var folderInput by remember { mutableStateOf("General") }
                val conversations = remember { mutableStateListOf<Conversation>() }
                val documents = remember { mutableStateListOf<StoredDocument>() }
                val folders = remember { mutableStateListOf<String>() }
                var selectedFolder by remember { mutableStateOf("General") }
                val messages = remember { mutableStateListOf<ChatLine>() }
                val tasks = remember { mutableStateListOf<PersistentTask>() }
                val chatListState = rememberLazyListState()

                LaunchedEffect(Unit) {
                    // Provider credentials are optional until an AI task is submitted.
                    runCatching {
                        conversations.addAll(chatStore.list())
                        val first = conversations.firstOrNull() ?: chatStore.create()
                        currentChatId = first.id
                        if (conversations.isEmpty()) conversations.add(first)
                        messages.addAll(chatStore.read(first.id))
                        documents.addAll(documentLibrary.list())
                        folders.addAll(documentLibrary.folders())
                    }.onFailure { error = "Could not read saved data: ${it.message}" }
                    tasks.addAll(taskEngine.list())
                }
                LaunchedEffect(messages.size) {
                    if (messages.isNotEmpty()) chatListState.animateScrollToItem(messages.lastIndex)
                }

                fun refreshTasks() {
                    tasks.clear()
                    tasks.addAll(taskEngine.list())
                }

                fun saveAndShow(line: ChatLine) {
                    chatStore.append(currentChatId, line)
                    conversations.clear()
                    conversations.addAll(chatStore.list())
                    messages.add(line)
                }

                fun executeTask(task: PersistentTask, key: String, snapshot: List<ChatLine>) {
                    busy = true
                    val intent = Intent(this@MainActivity, AgentForegroundService::class.java).apply {
                        action = AgentForegroundService.ACTION_RUN
                        putExtra(AgentForegroundService.EXTRA_TASK_ID, task.id)
                        putExtra(AgentForegroundService.EXTRA_CHAT_ID, currentChatId)
                    }
                    runCatching { ContextCompat.startForegroundService(this@MainActivity, intent) }
                        .onFailure { error = "Could not start service: ${it.message}"; busy = false }
                    refreshTasks()
                    busy = false
                }

                fun submitMessage() {
                    if (busy || input.isBlank() || !keyCheckComplete) return
                    if (apiKey.isBlank()) {
                        val retry = runCatching { GroqKeyStore(applicationContext, selectedProvider).read() }
                        val restored = retry.getOrDefault("")
                        if (restored.isNotBlank()) {
                            apiKey = restored
                            keyLoaded = true
                            error = ""
                        } else {
                            error = if (retry.isFailure) "Saved provider key unavailable: ${retry.exceptionOrNull()?.message}" else "Configure the selected AI provider in Settings."
                            return
                        }
                    }
                    val prompt = input.trim()
                    val key = apiKey.trim()
                    runCatching {
                        val task = taskEngine.enqueue(prompt)
                        saveAndShow(ChatLine("user", prompt))
                        task
                    }.onSuccess { task ->
                        input = ""
                        refreshTasks()
                        executeTask(task, key, messages.dropLast(1))
                    }.onFailure { error = "Could not save message: ${it.message}" }
                }

                val filePicker = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        runCatching {
                            val name = android.provider.OpenableColumns.DISPLAY_NAME.let { column ->
                                contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
                                    if (cursor.moveToFirst()) cursor.getString(0) else null
                                }
                            } ?: "Imported document"
                            documentLibrary.import(uri, folderInput, name)
                            documents.clear()
                            documents.addAll(documentLibrary.list())
                            folders.clear()
                            folders.addAll(documentLibrary.folders())
                        }.onFailure { error = "File import failed: ${it.message}" }
                    }
                }

                // Android speech recognition is independent of Groq and requires no API key.
                val voice = remember {
                    ContinuousVoiceRecognizer(applicationContext,
                        onText = { segment ->
                            input = (input.trimEnd() + " " + segment.trim()).trim()
                        },
                        onFailure = { message -> error = message })
                }
                val voiceState by voice.state.collectAsState()
                val listening = voiceState != VoiceState.IDLE
                DisposableEffect(voice) { onDispose { voice.stop() } }
                val microphonePermission = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) voice.start(voiceLocale)
                    else error = "Microphone permission denied"
                }

                val drawerState = rememberDrawerState(DrawerValue.Closed)
                val drawerScope = rememberCoroutineScope()
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    drawerContent = {
                        ModalDrawerSheet {
                            Text("Ignacio AI agent", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(20.dp))
                            listOf("Chats", "Tasks", "My files", "Settings").forEach { destination ->
                                NavigationDrawerItem(
                                    label = { Text(destination) },
                                    selected = (destination == "Chats" && !showSettings && !showTasks && !showDocuments) ||
                                        (destination == "Tasks" && showTasks) ||
                                        (destination == "My files" && showDocuments) ||
                                        (destination == "Settings" && showSettings),
                                    onClick = {
                                        showSettings = destination == "Settings"
                                        showTasks = destination == "Tasks"
                                        showDocuments = destination == "My files"
                                        showConversations = destination == "Chats"
                                        drawerScope.launch { drawerState.close() }
                                    },
                                    modifier = Modifier.padding(horizontal = 12.dp)
                                )
                            }
                        }
                    }
                ) {
                Scaffold(
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    topBar = {
                        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(onClick = { drawerScope.launch { drawerState.open() } }) { Text("☰") }
                                Text("Ignacio AI agent", style = MaterialTheme.typography.titleLarge, color = androidx.compose.ui.graphics.Color(0xFF1955B8))
                                TextButton(onClick = {
                                    showTasks = !showTasks
                                    showSettings = false
                                    showConversations = false
                                    showDocuments = false
                                }) { Text(if (showTasks) "Chat" else "Tasks") }
                            }
                            if (showSettings) {
                                Text("Settings", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    if (keyLoaded) "$selectedProvider API key saved securely on this device"
                                    else "$selectedProvider API key not configured",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                TextButton(onClick = { keyDraft = ""; showKeyEditor = !showKeyEditor }) {
                                    Text(if (showKeyEditor) "Close key settings" else if (keyLoaded) "Change $selectedProvider key" else "Set up $selectedProvider key")
                                }
                            if (showKeyEditor) {
                                OutlinedTextField(
                                    value = keyDraft,
                                    onValueChange = { keyDraft = it },
                                    label = { Text("New $selectedProvider API key") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    TextButton(onClick = {
                                        runCatching {
                                            GroqKeyStore(applicationContext, selectedProvider).save(keyDraft.trim())
                                            GroqKeyStore(applicationContext, selectedProvider).read()
                                        }
                                            .onSuccess { verified ->
                                                apiKey = verified
                                                keyDraft = ""
                                                keyLoaded = verified.isNotBlank()
                                                showKeyEditor = false
                                                keyStatus = "$selectedProvider key saved securely"
                                                error = ""
                                            }
                                            .onFailure { error = "Key save failed: ${it.message}" }
                                    }, enabled = keyDraft.isNotBlank()) { Text("Save key") }
                                    TextButton(onClick = {
                                        runCatching { GroqKeyStore(applicationContext, selectedProvider).clear() }
                                            .onSuccess {
                                                apiKey = ""
                                                keyDraft = ""
                                                keyLoaded = false
                                                keyStatus = "Saved key removed"
                                                error = ""
                                            }
                                            .onFailure { error = "Key removal failed: ${it.message}" }
                                    }) { Text("Remove key") }
                                }
                            }
                                if (keyStatus.isNotBlank()) Text(keyStatus, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    },
                    bottomBar = {
                        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
                            if (error.isNotBlank()) {
                                Text(error, color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall, maxLines = 3)
                            }
                            OutlinedTextField(
                                value = input,
                                onValueChange = { input = it },
                                label = { Text("Message") },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp, max = 112.dp),
                                minLines = 1,
                                maxLines = 3,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { if (voiceState == VoiceState.IDLE) submitMessage() })
                            )
                            if (listening) {
                                Text(if (voiceState == VoiceState.PROCESSING) "● Recognizing speech" else "● Listening — tap Stop when finished",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelMedium)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                var languageMenu by remember { mutableStateOf(false) }
                                Box(Modifier.weight(1f)) {
                                    TextButton(onClick = { languageMenu = true }) {
                                        Text(when (voiceLocale) {
                                            "ar-LB" -> "العربية (لبنان)"
                                            "ar-SA" -> "العربية (فصحى)"
                                            "fr-FR" -> "Français"
                                            else -> "English"
                                        })
                                    }
                                    DropdownMenu(expanded = languageMenu, onDismissRequest = { languageMenu = false }) {
                                        listOf(
                                            "ar-LB" to "العربية (لبنان)",
                                            "ar-SA" to "العربية (فصحى)",
                                            "en-US" to "English",
                                            "fr-FR" to "Français"
                                        ).forEach { (locale, label) ->
                                            DropdownMenuItem(text = { Text(label) }, onClick = {
                                                voiceLocale = locale
                                                languageMenu = false
                                            })
                                        }
                                    }
                                }
                                TextButton(modifier = Modifier.weight(1f), enabled = true, onClick = {
                                    keyboardController?.hide()
                                    error = ""
                                    if (voiceState == VoiceState.LISTENING) voice.stop()
                                    else if (voiceState == VoiceState.PROCESSING) Unit
                                    else if (ContextCompat.checkSelfPermission(
                                            this@MainActivity, Manifest.permission.RECORD_AUDIO
                                        ) == PackageManager.PERMISSION_GRANTED) voice.start(voiceLocale)
                                    else microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                                }) { Text(when (voiceState) { VoiceState.LISTENING -> "■ Stop"; VoiceState.PROCESSING -> "… Wait"; VoiceState.IDLE -> "🎤 Voice" }) }
                                Button(
                                    modifier = Modifier.weight(0.8f),
                                    enabled = !busy && voiceState == VoiceState.IDLE && input.isNotBlank(),
                                    onClick = { submitMessage() }
                                ) { Text(if (busy) "Running..." else "Send") }
                            }
                        }
                    }
                ) { insets ->
                    if (showConversations) {
                        LazyColumn(Modifier.fillMaxSize().padding(insets).padding(16.dp)) {
                            item {
                                Button(onClick = {
                                    val newChat = chatStore.create()
                                    currentChatId = newChat.id
                                    messages.clear()
                                    conversations.clear()
                                    conversations.addAll(chatStore.list())
                                    showConversations = false
                                }, enabled = !busy) { Text("+ New chat") }
                                TextButton(onClick = {
                                    showConversations = false
                                    showDocuments = true
                                    documents.clear()
                                    documents.addAll(documentLibrary.list())
                                }) { Text("My files") }
                                TextButton(onClick = { showConversations = false; showSettings = true }) { Text("Settings") }
                            }
                            items(conversations.toList(), key = { it.id }) { chat ->
                                TextButton(onClick = {
                                    currentChatId = chat.id
                                    messages.clear()
                                    messages.addAll(chatStore.read(chat.id))
                                    showConversations = false
                                }, enabled = !busy) { Text(chat.title) }
                            }
                        }
                    } else if (showDocuments) {
                        LazyColumn(Modifier.fillMaxSize().padding(insets).padding(16.dp)) {
                            item {
                                Text("My files", style = MaterialTheme.typography.titleLarge)
                                OutlinedTextField(
                                    value = folderInput,
                                    onValueChange = { folderInput = it },
                                    label = { Text("Folder name") },
                                    singleLine = true
                                )
                                Row {
                                    Button(onClick = {
                                        runCatching {
                                            documentLibrary.createFolder(folderInput)
                                            selectedFolder = folderInput.trim()
                                            folders.clear()
                                            folders.addAll(documentLibrary.folders())
                                        }.onFailure { error = "Folder error: ${it.message}" }
                                    }) { Text("Create folder") }
                                    Spacer(Modifier.width(8.dp))
                                    Button(onClick = { filePicker.launch(arrayOf("*/*")) }) { Text("Import file") }
                                }
                                TextButton(onClick = { showDocuments = false; showConversations = true }) {
                                    Text("Back to chats")
                                }
                                Text("Folders", style = MaterialTheme.typography.titleMedium)
                            }
                            items(folders.toList()) { folder ->
                                TextButton(onClick = { selectedFolder = folder; folderInput = folder }) {
                                    Text(if (selectedFolder == folder) "✓ $folder" else folder)
                                }
                            }
                            item { Text("Files in $selectedFolder", style = MaterialTheme.typography.titleMedium) }
                            items(documents.filter { it.folder == selectedFolder }, key = { it.id }) { doc ->
                                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                                    Text(doc.name)
                                    Text("${doc.size} bytes", style = MaterialTheme.typography.labelSmall)
                                    var expanded by remember { mutableStateOf(false) }
                                    TextButton(onClick = { expanded = !expanded }) { Text("Move to folder") }
                                    if (expanded) {
                                        folders.filter { it != doc.folder }.forEach { destination ->
                                            TextButton(onClick = {
                                                runCatching {
                                                    documentLibrary.move(doc.id, destination)
                                                    documents.clear()
                                                    documents.addAll(documentLibrary.list())
                                                }.onFailure { error = "Move failed: ${it.message}" }
                                                expanded = false
                                            }) { Text(destination) }
                                        }
                                    }
                                    HorizontalDivider()
                                }
                            }
                        }
                    } else if (showSettings) {
                        Column(Modifier.fillMaxSize().padding(insets).padding(20.dp)) {
                            Text("Settings", style = MaterialTheme.typography.headlineSmall)
                            Text("AI provider", style = MaterialTheme.typography.titleMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("gemini", "groq").forEach { provider ->
                                    FilterChip(
                                        selected = selectedProvider == provider,
                                        onClick = {
                                            providerSettings.select(provider)
                                            selectedProvider = provider
                                            apiKey = runCatching { GroqKeyStore(applicationContext, provider).read() }.getOrDefault("")
                                            keyLoaded = apiKey.isNotBlank()
                                            error = ""
                                        },
                                        label = { Text(if (provider == "gemini") "Gemini" else "Groq") }
                                    )
                                }
                            }
                            Text("Selected: $selectedProvider. AI tasks require an API key for that provider.")
                            OutlinedTextField(value = keyDraft, onValueChange = { keyDraft = it },
                                label = { Text("$selectedProvider API key") },
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth())
                            Button(onClick = {
                                runCatching {
                                    GroqKeyStore(applicationContext, selectedProvider).save(keyDraft.trim())
                                    apiKey = GroqKeyStore(applicationContext, selectedProvider).read()
                                    keyLoaded = apiKey.isNotBlank()
                                    keyDraft = ""
                                    keyStatus = "Provider key saved"
                                }.onFailure { error = "Key save failed: ${it.message}" }
                            }, enabled = keyDraft.isNotBlank()) { Text("Save provider key") }
                            Text("Voice provider: Android Speech (no Groq key required)")
                            Button(onClick = { exportLauncher.launch("Ignacio-AI-backup.json") }) {
                                Text("Export Data")
                            }
                            Button(onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) }) {
                                Text("Import Data")
                            }
                            Text("Export is unencrypted JSON. Save it privately in Downloads or another safe location.")
                            if (backupStatus.isNotBlank()) Text(backupStatus)
                            Text("Voice dictation uses Android speech recognition without a Groq key. AI chat and autonomous tasks still require a configured provider.", style = MaterialTheme.typography.bodyMedium)
                        }
                    } else if (showTasks) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize().padding(insets).padding(horizontal = 16.dp),
                            contentPadding = PaddingValues(bottom = 12.dp)
                        ) {
                            item { Text("Persistent tasks", style = MaterialTheme.typography.titleMedium) }
                            items(tasks.toList().reversed(), key = { it.id }) { task ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("${task.state}: ${task.request.take(100)}",
                                        modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                                    if (task.state == TaskState.QUEUED) {
                                        TextButton(enabled = !busy && apiKey.isNotBlank(),
                                            onClick = { executeTask(task, apiKey.trim(), messages.toList()) }) {
                                            Text("Run")
                                        }
                                    }
                                }
                                HorizontalDivider()
                            }
                        }
                    } else {
                        LazyColumn(
                            state = chatListState,
                            modifier = Modifier.fillMaxSize().padding(insets).padding(horizontal = 16.dp),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            if (messages.isEmpty()) item { Text("How can I help you?", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 48.dp, bottom = 16.dp)) }
                            items(messages.toList()) { line ->
                                Text(
                                    if (line.role == "user") "You" else "Ignacio",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelMedium
                                )
                                Surface(tonalElevation = if (line.role == "user") 2.dp else 0.dp, shape = MaterialTheme.shapes.large) {
                                    Text(line.content, modifier = Modifier.padding(12.dp))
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
