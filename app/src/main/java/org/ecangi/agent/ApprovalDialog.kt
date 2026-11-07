package org.ecangi.agent

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

@Composable
fun ApprovalDialog(request: ApprovalRequest?, onDecision: (String, Boolean) -> Unit) {
    if (request == null) return
    AlertDialog(
        onDismissRequest = { onDecision(request.id, false) },
        title = { Text("Explicit approval required") },
        text = { Text("Tool: ${request.tool}\nRecipient: ${request.destination}\nFull message:\n${request.content}") },
        confirmButton = { TextButton(onClick = { onDecision(request.id, true) }) { Text("Approve") } },
        dismissButton = { TextButton(onClick = { onDecision(request.id, false) }) { Text("Reject") } }
    )
}
