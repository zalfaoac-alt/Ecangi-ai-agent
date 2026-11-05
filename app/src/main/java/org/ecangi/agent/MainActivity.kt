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
                                    val result = runCatching { requestGroq(key, snapshot) }
                                    runOnUiThread {
                                        result.onSuccess { messages.add(ChatLine("assistant", it)) }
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

private fun requestGroq(apiKey: String, messages: List<ChatLine>): String {
    val connection = URL("https://api.groq.com/openai/v1/chat/completions")
        .openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "POST"
        connection.connectTimeout = 15000
        connection.readTimeout = 60000
        connection.doOutput = true
        connection.setRequestProperty("Authorization", "Bearer $apiKey")
        connection.setRequestProperty("Content-Type", "application/json")
        val turns = JSONArray()
        messages.forEach { turns.put(JSONObject().put("role", it.role).put("content", it.content)) }
        val payload = JSONObject().put("model", "llama-3.3-70b-versatile")
            .put("messages", turns).toString()
        connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        val status = connection.responseCode
        val body = (if (status in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: ""
        if (status !in 200..299) throw IllegalStateException("Groq HTTP $status: ${body.take(300)}")
        return JSONObject(body).getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content")
    } finally {
        connection.disconnect()
    }
}
