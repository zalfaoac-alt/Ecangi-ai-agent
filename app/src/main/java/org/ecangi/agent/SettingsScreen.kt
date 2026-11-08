package org.ecangi.agent

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
fun SettingsScreen(
    provider: String,
    onProviderSelected: (String) -> Unit,
    language: String,
    onLanguageSelected: (String) -> Unit,
    onSaveKey: (String) -> Boolean,
    onExport: () -> Unit,
    onImport: () -> Unit,
    status: String
) {
    var geminiDraft by rememberSaveable { mutableStateOf("") }
    var groqDraft by rememberSaveable { mutableStateOf("") }
    val keyDraft = if (provider == "gemini") geminiDraft else groqDraft
    fun updateDraft(value: String) { if (provider == "gemini") geminiDraft = value else groqDraft }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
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
        OutlinedTextField(
            value = keyDraft, onValueChange = { updateDraft(it) },
            label = { Text("${provider.replaceFirstChar { it.uppercase() }} API key") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(16.dp)
        )
        Button(enabled = keyDraft.isNotBlank(), onClick = {
            if (onSaveKey(keyDraft.trim())) updateDraft("")
        }) { Text("Save key") }
        Text("Speech recognition", style = MaterialTheme.typography.titleMedium)
        Text("Android Speech is available without an API key. Groq transcription requires a separate Groq key even when Gemini is selected.")
        TextButton(onClick = { onProviderSelected("groq") }) { Text("Configure Groq voice key") }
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
