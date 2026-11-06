package org.ecangi.agent

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

data class ChatLine(val role: String, val content: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val taskEngine = PersistentTaskEngine(applicationContext)
        val chatStore = ChatHistoryStore(applicationContext)
        val groqKeyStore = GroqKeyStore(applicationContext)
        taskEngine.recoverInterrupted()

        setContent {
            MaterialTheme {
                var apiKey by remember { mutableStateOf("") }
                var keyStatus by remember { mutableStateOf("") }
                var showKeyEditor by remember { mutableStateOf(false) }
                var keyLoaded by remember { mutableStateOf(false) }
                var input by remember { mutableStateOf("") }
                var busy by remember { mutableStateOf(false) }
                var error by remember { mutableStateOf("") }
                var showTasks by remember { mutableStateOf(false) }
                var showSettings by remember { mutableStateOf(false) }
                val messages = remember { mutableStateListOf<ChatLine>() }
                val tasks = remember { mutableStateListOf<PersistentTask>() }
                val chatListState = rememberLazyListState()

                LaunchedEffect(Unit) {
                    runCatching { groqKeyStore.read() }
                        .onSuccess { apiKey = it; keyLoaded = it.isNotBlank(); if (it.isNotBlank()) keyStatus = "Groq connected · key saved on device" else showKeyEditor = true }
                        .onFailure { error = "Saved Groq key unavailable: ${it.message}" }
                    runCatching { chatStore.read() }
                        .onSuccess { messages.addAll(it) }
                        .onFailure { error = "Could not read saved chat: ${it.message}" }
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
                    chatStore.append(line)
                    messages.add(line)
                }

                fun executeTask(task: PersistentTask, key: String, snapshot: List<ChatLine>) {
                    busy = true
                    error = ""
                    Thread {
                        val result = runCatching {
                            taskEngine.start(task.id)
                            val outcome = AgentRuntime(
                                tools = AgentToolRegistry(listOf(ClockTool(), LocalNotesTool(applicationContext), TaskQueryTool(applicationContext), ArithmeticTool()))
                            ).execute(key, task.request, snapshot)
                            taskEngine.finish(task.id, outcome)
                            outcome
                        }
                        if (result.isFailure) {
                            runCatching {
                                taskEngine.fail(task.id, result.exceptionOrNull()?.message ?: "Execution failed")
                            }
                        }
                        runOnUiThread {
                            result.onSuccess { outcome ->
                                runCatching {
                                    saveAndShow(ChatLine("assistant",
                                        "Task ${task.id.take(8)}:\n" +
                                        outcome.steps.joinToString("\n") + "\n\n" + outcome.answer))
                                }.onFailure { error = "Chat save failed: ${it.message}" }
                            }
                            result.onFailure { error = it.message ?: "Execution failed" }
                            refreshTasks()
                            busy = false
                        }
                    }.start()
                }

                fun submitMessage() {
                    if (busy || input.isBlank()) return
                    if (apiKey.isBlank()) {
                        error = "Enter your Groq API key to run this message."
                        return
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

                val speechLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    if (result.resultCode == Activity.RESULT_OK) {
                        val recognized = result.data
                            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                            ?.firstOrNull()
                        if (!recognized.isNullOrBlank()) input = recognized
                        else error = "Speech recognition returned no text"
                    } else {
                        error = "Speech recognition cancelled or unavailable"
                    }
                }

                Scaffold(
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    topBar = {
                        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(onClick = { showSettings = !showSettings; showTasks = false }) {
                                    Text(if (showSettings) "Back" else "☰")
                                }
                                Text("Ignacio AI agent", style = MaterialTheme.typography.titleLarge)
                                TextButton(onClick = { showTasks = !showTasks; showSettings = false }) {
                                    Text(if (showTasks) "Chat" else "Tasks")
                                }
                            }
                            if (showSettings) {
                                Text("Settings", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    if (keyLoaded) "Groq API key saved securely on this device"
                                    else "Groq API key not configured",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                TextButton(onClick = { showKeyEditor = !showKeyEditor }) {
                                    Text(if (showKeyEditor) "Close key settings" else if (keyLoaded) "Change Groq key" else "Set up Groq key")
                                }
                            if (showKeyEditor) {
                                OutlinedTextField(
                                    value = apiKey,
                                    onValueChange = { apiKey = it },
                                    label = { Text("Groq API key") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    TextButton(onClick = {
                                        runCatching { groqKeyStore.save(apiKey.trim()) }
                                            .onSuccess {
                                                keyLoaded = true
                                                showKeyEditor = false
                                                keyStatus = "Groq key saved securely"
                                                error = ""
                                            }
                                            .onFailure { error = "Key save failed: ${it.message}" }
                                    }, enabled = apiKey.isNotBlank()) { Text("Save key") }
                                    TextButton(onClick = {
                                        runCatching { groqKeyStore.clear() }
                                            .onSuccess {
                                                apiKey = ""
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
                                keyboardActions = KeyboardActions(onSend = { submitMessage() })
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(enabled = !busy, onClick = {
                                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-LB")
                                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ar-LB")
                                        putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
                                        putExtra(RecognizerIntent.EXTRA_PROMPT, "تحدث بالعربية اللبنانية")
                                    }
                                    try {
                                        speechLauncher.launch(intent)
                                    } catch (e: ActivityNotFoundException) {
                                        error = "No speech recognition app is installed"
                                    } catch (e: Exception) {
                                        error = "Voice input unavailable: ${e.message}"
                                    }
                                }) { Text("🎤 Voice") }
                                Button(
                                    enabled = !busy && input.isNotBlank(),
                                    onClick = { submitMessage() }
                                ) { Text(if (busy) "Running..." else "Send") }
                            }
                        }
                    }
                ) { insets ->
                    if (showSettings) {
                        Column(Modifier.fillMaxSize().padding(insets).padding(20.dp)) {
                            Text("Preferences and account settings", style = MaterialTheme.typography.bodyLarge)
                            Text("Your Groq key stays encrypted on this device. Changes are optional.", style = MaterialTheme.typography.bodyMedium)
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
