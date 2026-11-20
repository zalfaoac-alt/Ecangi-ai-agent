package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.input.PasswordVisualTransformation
import org.ecangi.agent.cleanv2.PendingToolApproval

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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("DeepSeek API key") },
        text = {
            Column {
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
            }
        },
        confirmButton = { TextButton(onClick = onSave) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
