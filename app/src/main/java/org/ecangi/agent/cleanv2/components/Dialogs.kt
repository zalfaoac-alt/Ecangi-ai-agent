package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalContext
import org.ecangi.agent.GroqKeyStore
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.PendingToolApproval
import org.ecangi.agent.iaaa.SovereignMemory

internal fun approvalTitle(tool: String): String =
    if (tool == "forget") "Approve deleting memory?" else "Approve saving a file?"

@Composable
fun ToolApprovalDialog(request: PendingToolApproval, onDecision: (String, Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onDecision(request.id, false) },
        title = { Text(approvalTitle(request.tool)) },
        text = {
            Column {
                if (request.tool == "forget") {
                    Text("This permanently deletes the selected memory entries.")
                    if (request.filename.isNotBlank()) Text("Target: " + request.filename)
                } else {
                    Text("File: " + request.filename)
                    Text(request.preview)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDecision(request.id, true) }) { Text("Approve") } },
        dismissButton = { TextButton(onClick = { onDecision(request.id, false) }) { Text("Deny") } }
    )
}

@Composable
fun ChatSettingsDialog(
    keyPresent: Boolean,
    keyDraft: String,
    settingsError: String,
    onDraftChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    val geminiStore = remember(context) { GroqKeyStore(context, "gemini") }
    var geminiDraft by remember { mutableStateOf("") }
    var geminiStatus by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("API keys") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(if (keyPresent) "A key is stored. Enter a replacement."
                     else "Enter your DeepSeek API key.")
                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = onDraftChange,
                    label = { Text("API key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
                if (settingsError.isNotBlank())
                    Text(settingsError, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(12.dp))
                Text("Gemini Vision — required only for image analysis")
                OutlinedTextField(
                    value = geminiDraft,
                    onValueChange = { geminiDraft = it; geminiStatus = "" },
                    label = { Text("Gemini API key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
                TextButton(onClick = {
                    try {
                        require(geminiDraft.isNotBlank()) { "Enter Gemini API key" }
                        val key = geminiDraft.trim()
                        geminiStore.save(key)
                        check(geminiStore.read() == key) { "Key verification failed" }
                        geminiDraft = ""
                        geminiStatus = "Gemini key saved securely"
                    } catch (e: Exception) {
                        geminiStatus = "Gemini key save failed: " + e.javaClass.simpleName
                    }
                }) { Text("Save Gemini key") }
                if (geminiStatus.isNotBlank()) Text(geminiStatus)
                Text("Images are analyzed by Gemini; descriptions are sent to DeepSeek.")
            }
        },
        confirmButton = { TextButton(onClick = onSave) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun MemoryDialog(memory: SovereignMemory, onDismiss: () -> Unit) {
    var entries by remember(memory) { mutableStateOf<List<SovereignMemory.Entry>>(emptyList()) }
    var loadError by remember(memory) { mutableStateOf<String?>(null) }
    LaunchedEffect(memory) {
        try {
            entries = memory.recallAll()
        } catch (e: Exception) {
            loadError = "Could not load memory: " + e.javaClass.simpleName
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Memory") },
        text = {
            when {
                loadError != null -> Text(loadError!!)
                entries.isEmpty() -> Text("No saved entries.")
                else -> LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(entries, key = { it.id }) { entry ->
                        Column(Modifier.padding(vertical = 8.dp)) {
                            Text(entry.key, style = MaterialTheme.typography.titleSmall)
                            Text(entry.value, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
