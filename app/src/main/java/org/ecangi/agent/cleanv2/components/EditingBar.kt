package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.tr

/** Shown over the message box while he edits a message he already sent. */
@Composable
internal fun editingBar(editing: Boolean, onCancel: () -> Unit) {
    if (!editing) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("eagle-editing"),
        verticalAlignment = Alignment.CenterVertically) {
        Text(tr("تعدّل رسالة سابقة. يبدأ الحديث من جديد من عندها، وتبقى النسخة القديمة محفوظة."), Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        TextButton(onClick = onCancel) { Text(tr("إلغاء")) }
    }
}

/** What the bar says; null when the chat is in no project. */
internal fun projectLabel(project: String): String? = project.trim().takeIf { it.isNotEmpty() }?.let { "📁 $it" }

/** The project of the open chat, over the message box: what Eagle remembers there stays inside it. */
@Composable
internal fun projectBar(project: String) {
    val label = projectLabel(project) ?: return
    Text(label, Modifier.padding(horizontal = 12.dp).testTag("eagle-chat-project"),
        maxLines = 1, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
