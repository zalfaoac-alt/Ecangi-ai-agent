package org.ecangi.agent

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.content.res.Configuration
import java.util.Locale
import androidx.compose.ui.res.stringResource
import android.speech.RecognizerIntent
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.activity.viewModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import kotlinx.coroutines.CoroutineScope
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
    private val chatViewModel: IgnacioViewModel by viewModels()
    override fun attachBaseContext(newBase: android.content.Context) {
        val language = newBase.getSharedPreferences("ignacio-ui-language", MODE_PRIVATE).getString("language", "en") ?: "en"
        val config = Configuration(newBase.resources.configuration)
        config.setLocale(Locale.forLanguageTag(language))
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val taskEngine = AgentProcessState.tasks(applicationContext)
        val chatStore = AgentProcessState.chats(applicationContext)
        val documentLibrary = DocumentLibrary(applicationContext)
        val groqKeyStore = GroqKeyStore(applicationContext)
        val searchKeyStore = GroqKeyStore(applicationContext, "tavily-key.enc", "ignacio-tavily-key-v1")
        val geminiKeyStore = GroqKeyStore(applicationContext, "gemini-key.enc", "ignacio-gemini-key-v1")
        val providerPreferences = getSharedPreferences("ignacio-providers-v1", MODE_PRIVATE)
        // E1: request once; a denial never blocks normal app use.
        val permissionPrefs = getSharedPreferences("ignacio-e1-permissions", MODE_PRIVATE)

        lifecycleScope.launch(Dispatchers.IO) { runCatching { AgentProcessState.recoverOnce(taskEngine) } }
        val startupKeyResult = runCatching { groqKeyStore.read() }
        val startupKey = startupKeyResult.getOrDefault("")
        // Import all existing JSON conversations to Room off the UI thread.
        // JSON files remain untouched for rollback and older app compatibility.
        Thread {
            runCatching {
                val memory = LocalMemoryRepository(applicationContext)
                chatStore.list().forEach { chat ->
                    memory.syncConversation(chat.id, chatStore.read(chat.id))
                }
            }.onFailure { android.util.Log.e("IgnacioMemory", "Background import failed", it) }
        }.start()

        setContent {
            IgnacioTheme {
                val phonePermissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { /* Denied permissions leave corresponding tools unavailable. */ }
                LaunchedEffect(Unit) {
                    val preferences = getSharedPreferences("ignacio-phone-permissions-v181", MODE_PRIVATE)
                    if (!preferences.getBoolean("requested", false)) {
                        preferences.edit().putBoolean("requested", true).apply()
                        val missing = arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.SEND_SMS, Manifest.permission.CALL_PHONE, Manifest.permission.READ_SMS)
                            .filter { ContextCompat.checkSelfPermission(this@MainActivity, it) != PackageManager.PERMISSION_GRANTED }
                        if (missing.isNotEmpty()) phonePermissionLauncher.launch(missing.toTypedArray())
                    }
                }
                val approvalPrompt by AgentApprovalCoordinator.pending.collectAsState()
                if (approvalPrompt != null) {
                    AlertDialog(
                        onDismissRequest = { AgentApprovalCoordinator.respond(false) },
                        title = { Text("Agent requests permission") },
                        text = { Text("Tool: ${approvalPrompt!!.tool}\nDetails: ${approvalPrompt!!.arguments}") },
                        confirmButton = { TextButton(onClick = { AgentApprovalCoordinator.respond(true) }) { Text("Approve") } },
                        dismissButton = { TextButton(onClick = { AgentApprovalCoordinator.respond(false) }) { Text("Deny") } }
                    )
                }
                var apiKey by remember { mutableStateOf(startupKey) }
                var selectedLLM by remember { mutableStateOf(providerPreferences.getString("llm", "GROQ") ?: "GROQ") }
                var selectedSpeech by remember { mutableStateOf(providerPreferences.getString("speech", "ANDROID") ?: "ANDROID") }
                var geminiKeyDraft by remember { mutableStateOf("") }
                var geminiKeyStatus by remember { mutableStateOf("") }
                var keyDraft by remember { mutableStateOf("") }
                var searchKeyDraft by remember { mutableStateOf("") }
                var searchKeyStatus by remember { mutableStateOf("") }
                var voiceLocale by remember { mutableStateOf(providerPreferences.getString("voice_locale", "en-US") ?: "en-US") }
                var uiLanguage by remember { mutableStateOf(getSharedPreferences("ignacio-ui-language", MODE_PRIVATE).getString("language", "en") ?: "en") }
                val keyboardController = LocalSoftwareKeyboardController.current
                var keyStatus by remember { mutableStateOf("") }
                var showKeyEditor by remember { mutableStateOf(false) }
                var keyLoaded by remember { mutableStateOf(startupKey.isNotBlank()) }
                var keyCheckComplete by remember { mutableStateOf(true) }
                val chatState by chatViewModel.chat.collectAsState()
                val input = chatState.input
                val busy = chatState.busy
                val currentChatId = chatState.currentChatId
                val conversations = chatState.conversations
                val messages = chatState.messages
                var error by remember { mutableStateOf("") }
                var showTasks by remember { mutableStateOf(false) }
                var showSettings by remember { mutableStateOf(false) }
                var showConversations by remember { mutableStateOf(false) }
                var showDocuments by remember { mutableStateOf(false) }
                var folderInput by remember { mutableStateOf("General") }
                val documents = remember { mutableStateListOf<StoredDocument>() }
                val folders = remember { mutableStateListOf<String>() }
                var selectedFolder by remember { mutableStateOf("General") }
                val tasks = remember { mutableStateListOf<PersistentTask>() }
                val chatListState = rememberLazyListState()
                val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
                val drawerScope = rememberCoroutineScope()
                var showNotes by remember { mutableStateOf(false) }
                var notesText by remember { mutableStateOf("") }
                fun closeDrawer() { drawerScope.launch { drawerState.close() } }
                fun openSection(section: String) {
                    showConversations = section == "history"
                    showTasks = section == "tasks"
                    showSettings = section == "settings"
                    showNotes = section == "notes"
                    showDocuments = false
                    if (section == "notes") {
                        drawerScope.launch {
                            notesText = withContext(Dispatchers.IO) {
                                runCatching { LocalNotesTool(applicationContext).run("""{"action":"read"}""") }
                                    .getOrDefault("[]")
                            }
                        }
                    }
                    closeDrawer()
                }

                LaunchedEffect(Unit) {
                    startupKeyResult.exceptionOrNull()?.let { error = "Saved Groq key unavailable: ${it.message}" }
                    runCatching {
                        withContext(Dispatchers.IO) {
                            val existing = chatStore.list()
                            val first = existing.firstOrNull() ?: chatStore.create()
                            val all = if (existing.isEmpty()) listOf(first) else existing
                            val lines = chatStore.read(first.id)
                            val docs = documentLibrary.list()
                            val dirs = documentLibrary.folders()
                            val savedTasks = taskEngine.list()
                            listOf(all, first, lines, docs, dirs, savedTasks)
                        }
                    }.onSuccess { loaded ->
                        @Suppress("UNCHECKED_CAST")
                        val loadedConversations = loaded[0] as List<Conversation>
                        val selected = loaded[1] as Conversation
                        @Suppress("UNCHECKED_CAST")
                        val loadedMessages = loaded[2] as List<ChatLine>
                        chatViewModel.initialize(loadedConversations, selected, loadedMessages)
                        @Suppress("UNCHECKED_CAST")
                        documents.addAll(loaded[3] as List<StoredDocument>)
                        @Suppress("UNCHECKED_CAST")
                        folders.addAll(loaded[4] as List<String>)
                        @Suppress("UNCHECKED_CAST")
                        tasks.addAll(loaded[5] as List<PersistentTask>)
                    }.onFailure { error = "Could not read saved data: ${it.message}" }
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
                    chatViewModel.setConversations(chatStore.list())
                    chatViewModel.appendMessage(line)
                }

                fun executeTask(task: PersistentTask, key: String, snapshot: List<ChatLine>) {
                    chatViewModel.setBusy(true)
                    val taskChatId = chatViewModel.chat.value.currentChatId
                    error = ""
                    AgentTaskWorkers.execute {
                        val result = runCatching {
                            taskEngine.start(task.id)
                            val memory = LocalMemoryRepository(applicationContext)
                            val existingLines = chatStore.read(taskChatId)
                            memory.syncConversation(taskChatId, existingLines)
                            val recalled = memory.context(taskChatId, task.request)
                            val priorResearch = memory.recentResearchContext(taskChatId)
                            val outcome = AgentRuntime(
                                transport = if (selectedLLM == "GEMINI") GeminiProvider() else GroqTransport(),
                                tools = AgentToolRegistry(listOf(
                                    ClockTool(), LocalNotesTool(applicationContext),
                                    ContactsReadAdapter(applicationContext), DeviceStatusAdapter(applicationContext),
                                    SovereignToolAdapter(ReadSMSLogTool(applicationContext)),
                                    SovereignToolAdapter(SendSMSTool(applicationContext)),
                                    SovereignToolAdapter(MakeCallTool(applicationContext)),
                                    TaskQueryTool(applicationContext), ArithmeticTool(), NotificationTool(applicationContext),
                                    WebSearchTool(readKey = { searchKeyStore.read() },
                                        onResearch = { query, results ->
                                            memory.recordResearch(taskChatId, query, results)
                                        })
                                ), approval = AgentApprovalCoordinator::request)
                            ).execute(if (selectedLLM == "GEMINI") geminiKeyStore.read() else key, task.request, recalled, priorResearch)
                            taskEngine.finish(task.id, outcome)
                            val displayed = if (outcome.succeeded) outcome.answer
                                else "عذراً، لم أتمكن من تنفيذ طلبك. يرجى المحاولة مجدداً."
                            android.util.Log.i("IgnacioTask", "Task ${task.id.take(8)} status=${if (outcome.succeeded) "COMPLETED" else "FAILED"}; steps=${outcome.steps.joinToString(" | ")}")
                            // JSON is authoritative; Room is rebuilt from JSON if mirroring fails.
                            chatStore.append(taskChatId, ChatLine("assistant", displayed))
                            runCatching { memory.syncConversation(taskChatId, chatStore.read(taskChatId)) }
                                .onFailure { android.util.Log.w("IgnacioMemory", "Room mirror deferred", it) }
                            outcome
                        }
                        if (result.isFailure) {
                            runCatching {
                                taskEngine.fail(task.id, result.exceptionOrNull()?.message ?: "Execution failed")
                            }
                        }
                        runOnUiThread {
                            if (!isDestroyed && !isFinishing) {
                                result.onSuccess {
                                    chatViewModel.refreshMessagesIfCurrent(taskChatId, chatStore.read(taskChatId))
                                    chatViewModel.setConversations(chatStore.list())
                                }
                                result.onFailure { error = "عذراً، تعذّر إكمال العملية. يرجى المحاولة مجدداً." }
                                refreshTasks()
                                chatViewModel.setBusy(false)
                            }
                        }
                    }
                }

                fun submitMessage() {
                    if (busy || input.isBlank() || !keyCheckComplete) return
                    if (selectedLLM == "GEMINI" && geminiKeyStore.read().isBlank()) {
                        error = "Gemini key not saved. Open Settings to configure it."
                        return
                    }
                    if (selectedLLM == "GROQ" && apiKey.isBlank()) {
                        val retry = runCatching { groqKeyStore.read() }
                        val restored = retry.getOrDefault("")
                        if (restored.isNotBlank()) {
                            apiKey = restored
                            keyLoaded = true
                            error = ""
                        } else {
                            error = if (retry.isFailure) "Saved Groq key unavailable: ${retry.exceptionOrNull()?.message}" else "Groq key not saved on this installation. Open Settings to configure it."
                            return
                        }
                    }
                    val prompt = input.trim()
                    val key = apiKey.trim()
                    chatViewModel.setBusy(true)
                    val chatId = chatViewModel.chat.value.currentChatId
                    lifecycleScope.launch {
                        val saved = runCatching {
                            withContext(Dispatchers.IO) {
                                val task = taskEngine.enqueue(prompt)
                                chatStore.append(chatId, ChatLine("user", prompt))
                                Triple(task, chatStore.list(), taskEngine.list())
                            }
                        }
                        saved.onSuccess { (task, updatedChats, updatedTasks) ->
                            chatViewModel.setInput("")
                            chatViewModel.setConversations(updatedChats)
                            if (chatViewModel.chat.value.currentChatId == chatId) chatViewModel.appendMessage(ChatLine("user", prompt))
                            tasks.clear()
                            tasks.addAll(updatedTasks)
                            val serviceIntent = Intent(this@MainActivity, AgentForegroundService::class.java)
                                .putExtra(AgentForegroundService.EXTRA_TASK_ID, task.id)
                                .putExtra(AgentForegroundService.EXTRA_CONVERSATION_ID, chatId)
                            ContextCompat.startForegroundService(this@MainActivity, serviceIntent)
                            chatViewModel.setBusy(false)
                        }.onFailure {
                            error = "Could not save message: ${it.message}"
                            chatViewModel.setBusy(false)
                        }
                    }
                }

                LaunchedEffect(Unit) {
                    AgentTaskDatabase.get(applicationContext).tasks().observeAll().collect { records ->
                        withContext(Dispatchers.Main) {
                            if (records.isNotEmpty()) {
                                refreshTasks()
                                val current = chatViewModel.chat.value.currentChatId
                                if (current.isNotBlank()) {
                                    chatViewModel.refreshMessagesIfCurrent(current, chatStore.read(current))
                                }
                            }
                        }
                    }
                }
                val notificationPermission = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (!granted) error = "لإرسال التذكيرات، اسمح بإشعارات Ignacio من إعدادات الهاتف."
                }
                LaunchedEffect(Unit) {
                    if (android.os.Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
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

                val voice: VoiceProvider = remember(selectedSpeech) {
                    if (selectedSpeech == "ANDROID") AndroidSpeechProvider(applicationContext,
                        onText = { segment -> chatViewModel.appendInput(segment) },
                        onError = { error = it })
                    else ManualVoiceController(applicationContext,
                        readKey = { groqKeyStore.read() },
                        onText = { segment ->
                            chatViewModel.appendInput(segment)
                        },
                        onError = { error = it })
                }
                val voiceState by voice.state.collectAsState()
                val microphoneLevel by voice.level.collectAsState()
                val listening = voiceState != VoiceState.IDLE
                DisposableEffect(voice) { onDispose { voice.dispose() } }
                val microphonePermission = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) voice.start(voiceLocale)
                    else error = "Microphone permission denied"
                }

                VoiceRecordingDialog(
                    state = voiceState,
                    level = microphoneLevel,
                    onStop = { voice.stop() }
                )

                val settingsPanel: @Composable () -> Unit = {
                                Text(stringResource(R.string.settings), style = MaterialTheme.typography.titleMedium)
                                Text(stringResource(R.string.language), style = MaterialTheme.typography.titleSmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("en" to "English", "fr" to "Français", "ar" to "العربية").forEach { (code, name) ->
                                        FilterChip(selected = uiLanguage == code, onClick = {
                                            if (uiLanguage != code) {
                                                getSharedPreferences("ignacio-ui-language", MODE_PRIVATE).edit().putString("language", code).apply()
                                                uiLanguage = code
                                                recreate()
                                            }
                                        }, label = { Text(name) })
                                    }
                                }
                                Text(
                                    if (keyLoaded) "Groq API key saved securely on this device"
                                    else "Groq API key not configured",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                TextButton(onClick = { keyDraft = ""; showKeyEditor = !showKeyEditor }) {
                                    Text(if (showKeyEditor) "Close key settings" else if (keyLoaded) "Change Groq key" else "Set up Groq key")
                                }
                            if (showKeyEditor) {
                                OutlinedTextField(
                                    value = keyDraft,
                                    onValueChange = { keyDraft = it },
                                    label = { Text("New Groq API key") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    TextButton(onClick = {
                                        runCatching {
                                            groqKeyStore.save(keyDraft.trim())
                                            groqKeyStore.read()
                                        }
                                            .onSuccess { verified ->
                                                apiKey = verified
                                                keyDraft = ""
                                                keyLoaded = verified.isNotBlank()
                                                showKeyEditor = false
                                                keyStatus = "Groq key saved securely"
                                                error = ""
                                            }
                                            .onFailure { error = "Key save failed: ${it.message}" }
                                    }, enabled = keyDraft.isNotBlank()) { Text("Save key") }
                                    TextButton(onClick = {
                                        runCatching { groqKeyStore.clear() }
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
                                Text(stringResource(R.string.ai_provider), style = MaterialTheme.typography.titleSmall)
                                Row {
                                    listOf("GROQ", "GEMINI").forEach { option ->
                                        FilterChip(selected = selectedLLM == option, onClick = {
                                            selectedLLM = option
                                            providerPreferences.edit().putString("llm", option).apply()
                                        }, label = { Text(option) }, modifier = Modifier.padding(end = 8.dp))
                                    }
                                }
                                OutlinedTextField(value = geminiKeyDraft, onValueChange = { geminiKeyDraft = it },
                                    label = { Text("Gemini API key (optional)") },
                                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                                TextButton(onClick = {
                                    runCatching {
                                        geminiKeyStore.save(geminiKeyDraft.trim())
                                        check(geminiKeyStore.read() == geminiKeyDraft.trim())
                                    }.onSuccess { geminiKeyDraft = ""; geminiKeyStatus = "Gemini key saved securely" }
                                     .onFailure { geminiKeyStatus = "Gemini key could not be saved" }
                                }, enabled = geminiKeyDraft.isNotBlank()) { Text("Save Gemini key") }
                                if (geminiKeyStatus.isNotBlank()) Text(geminiKeyStatus)
                                Text(stringResource(R.string.voice_recognition), style = MaterialTheme.typography.titleSmall)
                                Row {
                                    listOf("ANDROID", "GROQ_WHISPER").forEach { option ->
                                        FilterChip(selected = selectedSpeech == option, onClick = {
                                            if (selectedSpeech != option) {
                                                selectedSpeech = option
                                                providerPreferences.edit().putString("speech", option).apply()
                                            }
                                        }, label = { Text(if (option == "ANDROID") "Android" else "Groq Whisper") }, modifier = Modifier.padding(end = 8.dp))
                                    }
                                }
                                Text(stringResource(R.string.web_search), style = MaterialTheme.typography.titleSmall)
                                OutlinedTextField(
                                    value = searchKeyDraft,
                                    onValueChange = { searchKeyDraft = it },
                                    label = { Text("Tavily API key") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row {
                                    TextButton(onClick = {
                                        runCatching {
                                            searchKeyStore.save(searchKeyDraft.trim())
                                            check(searchKeyStore.read() == searchKeyDraft.trim())
                                        }.onSuccess {
                                            searchKeyDraft = ""
                                            searchKeyStatus = "Search key saved securely"
                                        }.onFailure { searchKeyStatus = "Search key error: ${it.message}" }
                                    }, enabled = searchKeyDraft.isNotBlank()) { Text("Save search key") }
                                    TextButton(onClick = {
                                        runCatching { searchKeyStore.clear() }
                                            .onSuccess { searchKeyDraft = ""; searchKeyStatus = "Search key removed" }
                                            .onFailure { searchKeyStatus = "Key removal failed: ${it.message}" }
                                    }) { Text("Remove") }
                                }
                                if (searchKeyStatus.isNotBlank()) Text(searchKeyStatus, style = MaterialTheme.typography.labelSmall)
                                Spacer(Modifier.height(80.dp))

                }
                CompositionLocalProvider(LocalLayoutDirection provides (if (uiLanguage == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr)) {
                if (showSettings) {
                    IgnacioSettingsScreen(onBack = { openSection("chat") }, content = settingsPanel)
                } else {
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    drawerContent = {
                        ModalDrawerSheet(drawerContainerColor = Color(0xFFF8FAFF), drawerContentColor = Color(0xFF10213B)) {
                            Text("Ignacio", style = MaterialTheme.typography.headlineSmall,
                                color = Color(0xFF155DFC),
                                modifier = Modifier.padding(20.dp))
                            HorizontalDivider()
                            NavigationDrawerItem(label = { Text(stringResource(R.string.new_chat), color = Color(0xFF10213B)) }, selected = false, onClick = {
                                if (!busy) {
                                    drawerScope.launch {
                                        val newChat = withContext(Dispatchers.IO) { chatStore.create() }
                                        val updated = withContext(Dispatchers.IO) { chatStore.list() }
                                        chatViewModel.showConversation(newChat.id, emptyList(), updated)
                                        openSection("chat")
                                    }
                                }
                            })
                            NavigationDrawerItem(label = { Text(stringResource(R.string.tasks), color = Color(0xFF10213B)) }, selected = showTasks, onClick = { openSection("tasks") })
                            NavigationDrawerItem(label = { Text(stringResource(R.string.notes), color = Color(0xFF10213B)) }, selected = showNotes, onClick = { openSection("notes") })
                            NavigationDrawerItem(label = { Text(stringResource(R.string.history), color = Color(0xFF10213B)) }, selected = showConversations, onClick = { openSection("history") })
                            NavigationDrawerItem(label = { Text(stringResource(R.string.settings), color = Color(0xFF10213B)) }, selected = showSettings, onClick = { openSection("settings") })
                        }
                    }
                ) {
                Scaffold(
                    containerColor = Color.Transparent,
                    modifier = Modifier.background(Brush.verticalGradient(listOf(Color(0xFFF1F6FF), Color(0xFFEFE6FF), Color(0xFFFFF7D9)))),
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    topBar = {
                        Column(Modifier.fillMaxWidth().statusBarsPadding().heightIn(max = if (showSettings) 480.dp else 90.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp)) {
                            Row(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(Color(0xFF155DFC), Color(0xFF7C3AED))), shape = MaterialTheme.shapes.large).padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = {
                                    drawerScope.launch { drawerState.open() }
                                }) { Text(if (showConversations) "Back" else "☰", color = Color.White) }
                                Text("Ignacio AI agent", style = MaterialTheme.typography.titleLarge, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                TextButton(onClick = {
                                    openSection(if (showTasks) "chat" else "tasks")
                                }) { Text(if (showTasks) stringResource(R.string.chat) else stringResource(R.string.tasks), color = Color(0xFFFFE36D), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            }
                        }
                    },
                    bottomBar = {
                        if (!showSettings) Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
                            if (error.isNotBlank()) {
                                Text(error, color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall, maxLines = 3)
                            }
                            OutlinedTextField(
                                value = input,
                                onValueChange = { chatViewModel.setInput(it) },
                                label = { Text(stringResource(R.string.message)) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp, max = 112.dp),
                                minLines = 1,
                                maxLines = 3,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { if (listening) voice.stop() else if (voiceState == VoiceState.IDLE) submitMessage() })
                            )
                            if (listening) {
                                Text(if (voiceState == VoiceState.PROCESSING) "● Transcribing — please wait" else "● Recording — tap Stop to transcribe",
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
                                                providerPreferences.edit().putString("voice_locale", locale).apply()
                                                languageMenu = false
                                            })
                                        }
                                    }
                                }
                                Button(modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = if (listening) Color(0xFFE53935) else Color(0xFF00A86B)), enabled = true, onClick = {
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
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF155DFC)),
                                    modifier = Modifier.weight(0.8f),
                                    enabled = !busy && voiceState == VoiceState.IDLE && input.isNotBlank(),
                                    onClick = { submitMessage() }
                                ) { Text(if (busy) stringResource(R.string.running) else stringResource(R.string.send)) }
                            }
                        }
                    }
                ) { insets ->
                    if (showConversations) {
                        LazyColumn(Modifier.fillMaxSize().padding(insets).padding(16.dp)) {
                            item {
                                Button(onClick = {
                                    drawerScope.launch {
                                        val (newChat, allChats) = withContext(Dispatchers.IO) {
                                            val created = chatStore.create()
                                            created to chatStore.list()
                                        }
                                        chatViewModel.showConversation(newChat.id, emptyList(), allChats)
                                        openSection("chat")
                                    }
                                }, enabled = !busy) { Text("+ New chat") }
                                TextButton(onClick = {
                                    showConversations = false
                                    showDocuments = true
                                    documents.clear()
                                    documents.addAll(documentLibrary.list())
                                }) { Text(stringResource(R.string.my_files)) }
                                TextButton(onClick = { showConversations = false; showSettings = true }) { Text(stringResource(R.string.settings)) }
                            }
                            items(conversations.toList(), key = { it.id }) { chat ->
                                TextButton(onClick = {
                                    drawerScope.launch {
                                        val lines = withContext(Dispatchers.IO) { chatStore.read(chat.id) }
                                        chatViewModel.showConversation(chat.id, lines)
                                        openSection("chat")
                                    }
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
                    } else if (showNotes) {
                        LazyColumn(Modifier.fillMaxSize().padding(insets).padding(16.dp)) {
                            item {
                                Text("الملاحظات المحفوظة", style = MaterialTheme.typography.titleLarge)
                                Spacer(Modifier.height(12.dp))
                                Text(notesText, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    } else if (showTasks) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize().padding(insets).padding(horizontal = 16.dp),
                            contentPadding = PaddingValues(bottom = 12.dp)
                        ) {
                            item { Text(stringResource(R.string.tasks), style = MaterialTheme.typography.titleMedium) }
                            items(tasks.toList().reversed(), key = { it.id }) { task ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("${task.state}: ${task.request.take(100)}",
                                        modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                                    if (task.state == TaskState.QUEUED) {
                                        TextButton(enabled = !busy && (if (selectedLLM == "GEMINI") geminiKeyStore.read().isNotBlank() else apiKey.isNotBlank()),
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
                            if (messages.isEmpty()) item { Text(stringResource(R.string.help), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 48.dp, bottom = 16.dp)) }
                            items(messages.toList()) { line ->
                                Text(
                                    if (line.role == "user") "You" else "Ignacio",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelMedium
                                )
                                Surface(color = if (line.role == "user") Color(0xFFD8E7FF) else Color.White.copy(alpha = 0.88f), tonalElevation = 3.dp, shadowElevation = 3.dp, shape = MaterialTheme.shapes.large) {
                                    ChatMessageText(line.content, modifier = Modifier.padding(12.dp))
                                }
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                    }
                }
                } // ModalNavigationDrawer
                } // settings vs main
                } // Locale direction
            }
        }
    }
}

@Composable
private fun IgnacioSettingsScreen(onBack: () -> Unit, content: @Composable () -> Unit) {
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            Row(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(Color(0xFF155DFC), Color(0xFF7C3AED)))).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("‹", color = Color.White, style = MaterialTheme.typography.headlineSmall) }
                Text(stringResource(R.string.settings), color = Color.White, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    ) { innerPadding ->
        Column(Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 80.dp)) {
            content()
        }
    }
}
