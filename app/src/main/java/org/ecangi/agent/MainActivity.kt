package org.ecangi.agent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ChatLine(val role: String, val content: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                var apiKey by remember { mutableStateOf("") }
                var input by remember { mutableStateOf("") }
                var busy by remember { mutableStateOf(false) }
                var error by remember { mutableStateOf("") }
                val messages = remember { mutableStateListOf<ChatLine>() }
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
                        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                        OutlinedTextField(value = input, onValueChange = { input = it },
                            label = { Text("Message") }, modifier = Modifier.fillMaxWidth())
                        Button(
                            enabled = !busy && input.isNotBlank() && apiKey.isNotBlank(),
                            onClick = {
                                val prompt = input.trim()
                                val key = apiKey.trim()
                                messages.add(ChatLine("user", prompt))
                                input = ""
                                error = ""
                                busy = true
                                val snapshot = messages.toList()
                                Thread {
                                    val result = runCatching { AgentRuntime().execute(key, prompt) }
                                    runOnUiThread {
                                        result.onSuccess { messages.add(ChatLine("assistant", "Plan:\\n" + it.steps.joinToString("\\n") + "\\n\\n" + it.answer)) }
                                        result.onFailure { error = it.message ?: "Connection failed" }
                                        busy = false
                                    }
                                }.start()
                            }
                        ) { Text(if (busy) "Sending..." else "Send") }
                    }
                }
            }
        }
    }
}

