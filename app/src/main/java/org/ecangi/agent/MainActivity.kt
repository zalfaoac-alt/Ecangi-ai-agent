package org.ecangi.agent

import android.os.Bundle
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

data class ChatLine(val role: String, val content: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val taskEngine = PersistentTaskEngine(applicationContext)
        taskEngine.recoverInterrupted()
        setContent {
            MaterialTheme {
                var apiKey by remember { mutableStateOf("") }
                var input by remember { mutableStateOf("") }
                var busy by remember { mutableStateOf(false) }
                var error by remember { mutableStateOf("") }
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
                val messages = remember { mutableStateListOf<ChatLine>() }
                val tasks = remember { mutableStateListOf<PersistentTask>().also { it.addAll(taskEngine.list()) } }
                fun refreshTasks() { tasks.clear(); tasks.addAll(taskEngine.list()) }
                fun executeTask(task: PersistentTask, key: String, snapshot: List<ChatLine>) {
                    busy = true
                    error = ""
                    Thread {
                        val result = runCatching {
                            taskEngine.start(task.id)
                            val outcome = AgentRuntime(tools = AgentToolRegistry(listOf(ClockTool(), LocalNotesTool(applicationContext))))
                                .execute(key, task.request, snapshot)
                            taskEngine.finish(task.id, outcome)
                            outcome
                        }
                        if (result.isFailure) {
                            runCatching { taskEngine.fail(task.id, result.exceptionOrNull()?.message ?: "Execution failed") }
                        }
                        runOnUiThread {
                            result.onSuccess { messages.add(ChatLine("assistant", "Task ${task.id.take(8)}:\\n" + it.steps.joinToString("\\n") + "\\n\\n" + it.answer)) }
                            result.onFailure { error = it.message ?: "Execution failed" }
                            refreshTasks()
                            busy = false
                        }
                    }.start()
                }
                Scaffold { insets ->
                    Column(Modifier.fillMaxSize().padding(insets).padding(16.dp)) {
                        Text("Ignacio AI agent", style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = apiKey, onValueChange = { apiKey = it },
                            label = { Text("Groq API key (session only)") },
                            modifier = Modifier.fillMaxWidth(),
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            singleLine = true
                        )
                        Text("Your key is not saved on this device.", style = MaterialTheme.typography.bodySmall)
                        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                            items(messages.toList()) { line ->
                                Text("${if (line.role == "user") "You" else "Ignacio"}: ${line.content}", modifier = Modifier.padding(vertical = 8.dp))
                            }
                        }
                        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, maxLines = 2)
                        OutlinedTextField(value = input, onValueChange = { input = it },
                            label = { Text("Message") }, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp, max = 150.dp), maxLines = 5)
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your message")
                                }
                                try {
                                    speechLauncher.launch(intent)
                                } catch (e: ActivityNotFoundException) {
                                    error = "No speech recognition app is installed"
                                } catch (e: Exception) {
                                    error = "Voice input unavailable: ${e.message}"
                                }
                            }
                        ) { Text("🎤 Microphone · Voice input") }
                        Button(
                            enabled = !busy && input.isNotBlank() && apiKey.isNotBlank(),
                            onClick = {
                                val prompt = input.trim()
                                val key = apiKey.trim()
                                val created = runCatching { taskEngine.enqueue(prompt) }
                                created.onSuccess { task ->
                                    messages.add(ChatLine("user", prompt))
                                    input = ""
                                    refreshTasks()
                                    executeTask(task, key, messages.toList())
                                }.onFailure { error = it.message ?: "Could not queue task" }
                            }
                        ) { Text(if (busy) "Running..." else "Queue and run") }
                        Column(Modifier.weight(0.45f, fill = false).verticalScroll(rememberScrollState())) {
                        Text("Persistent tasks", style = MaterialTheme.typography.titleMedium)
                        tasks.takeLast(5).reversed().forEach { task ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${task.state}: ${task.request.take(35)}", modifier = Modifier.weight(1f))
                                if (task.state == TaskState.QUEUED) {
                                    TextButton(enabled = !busy && apiKey.isNotBlank(),
                                        onClick = { executeTask(task, apiKey.trim(), messages.toList()) }) {
                                        Text("Run")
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

