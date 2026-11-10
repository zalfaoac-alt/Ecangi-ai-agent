package org.ecangi.agent

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

@Composable
fun ApprovalDialog(request: ApprovalRequest?, onDecision: (String, Boolean) -> Unit) {
    if (request == null) return
    AlertDialog(
        onDismissRequest = { onDecision(request.id, false) },
        title = { Text(stringResource(R.string.approval_title)) },
        text = { Text(stringResource(R.string.approval_detail, request.tool, request.destination, request.content)) },
        confirmButton = { TextButton(onClick = { onDecision(request.id, true) }) { Text(stringResource(R.string.approve)) } },
        dismissButton = { TextButton(onClick = { onDecision(request.id, false) }) { Text(stringResource(R.string.reject)) } }
    )
}
