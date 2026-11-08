package org.ecangi.agent

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    provider: String,
    onProviderSelected: (String) -> Unit,
    language: String,
    onLanguageSelected: (String) -> Unit,
    onSaveKey: (String) -> Boolean,
    onExport: () -> Unit,
    onImport: () -> Unit,
    status: String,
    keySaved: Boolean
) {
    val clipboard = LocalClipboardManager.current
    val androidClipboard = LocalContext.current.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    val diagnosticScope = rememberCoroutineScope()
    var diagnosticRunning by remember { mutableStateOf(false) }
    var diagnosticResult by remember { mutableStateOf("") }
    val context = LocalContext.current
    var revealKey by rememberSaveable { mutableStateOf(false) }
    var geminiDraft by rememberSaveable { mutableStateOf("") }
    var groqDraft by rememberSaveable { mutableStateOf("") }
    val keyDraft = if (provider == "gemini") geminiDraft else groqDraft
    fun updateDraft(value: String) { if (provider == "gemini") geminiDraft = value else groqDraft }
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        Text("AI provider", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("gemini", "groq").forEach { option ->
                FilterChip(
                    selected = provider == option,
                    onClick = { onProviderSelected(option) },
                    label = { Text(if (option == "gemini") "Gemini" else "Groq") }
                )
            }
        }
        Text("Provider API key", style = MaterialTheme.typography.titleMedium)
        Text(if (keySaved) "Saved key available (local preferences)" else "No saved key for selected provider", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            value = keyDraft, onValueChange = { updateDraft(it) },
            label = { Text("${provider.replaceFirstChar { it.uppercase() }} API key") },
            visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            readOnly = false,
            enabled = true,
            shape = RoundedCornerShape(16.dp)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val pasted = androidClipboard.primaryClip?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)?.coerceToText(context)?.toString()
                    ?: clipboard.getText()?.text
                if (!pasted.isNullOrBlank()) updateDraft(pasted.trim())
                else android.widget.Toast.makeText(context, "Clipboard is empty", android.widget.Toast.LENGTH_SHORT).show()
            }) { Text("Paste key") }
            TextButton(onClick = { revealKey = !revealKey }) { Text(if (revealKey) "Hide" else "Show") }
        }
        Button(enabled = keyDraft.isNotBlank(), onClick = {
            if (onSaveKey(keyDraft.trim())) {
                android.widget.Toast.makeText(context, "تم الحفظ", android.widget.Toast.LENGTH_SHORT).show()
                updateDraft("")
            }
        }) { Text("Save key") }
        Button(enabled = !diagnosticRunning, onClick = {
            diagnosticRunning = true
            diagnosticResult = "Testing Groq connection..."
            diagnosticScope.launch {
                diagnosticResult = try {
                    withContext(Dispatchers.IO) {
                        runGroqDiagnostic(GroqKeyStore(context, "groq").read())
                    }
                } finally {
                    diagnosticRunning = false
                }
            }
        }) { Text(if (diagnosticRunning) "Testing..." else "Test Groq Connection") }
        if (diagnosticResult.isNotBlank()) {
            Text(diagnosticResult, style = MaterialTheme.typography.bodySmall)
        }
        Text("Voice input uses your keyboard microphone; no Groq key is required for dictation.")
        Text("Language", style = MaterialTheme.typography.titleMedium)
        listOf("en-US" to "English", "fr-FR" to "Français",
            "ar-LB" to "العربية (لبنان)", "ar-SA" to "العربية (فصحى)").forEach { (code, label) ->
            Row {
                RadioButton(selected = language == code, onClick = { onLanguageSelected(code) })
                TextButton(onClick = { onLanguageSelected(code) }) { Text(label) }
            }
        }
        HorizontalDivider()
        Text("Data management", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onExport) { Text("Export Data") }
            OutlinedButton(onClick = onImport) { Text("Import Data") }
        }
        Text("Exports are unencrypted JSON; store them privately.",
            style = MaterialTheme.typography.bodySmall)
        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.primary)
    }
}
