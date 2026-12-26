package org.ecangi.agent.cleanv2.components

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatExport
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.shareOutput
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.projects.ProjectTools

/** Chats grouped by project: the names come from his chats and from the projects Eagle already follows for him. */
internal object ChatProjects {
    private const val MAX_NAME = 60

    fun clean(name: String): String = name.replace(Regex("\\s+"), " ").trim().take(MAX_NAME)

    fun names(sessions: List<ChatSession>): List<String> =
        sessions.filter { !it.trashed }.map { it.project }.filter { it.isNotBlank() }.distinct().sorted()

    /** Chats of [project]; null means every chat. */
    fun of(sessions: List<ChatSession>, project: String?): List<ChatSession> =
        if (project == null) sessions else sessions.filter { it.project == project }
}

/** The row of project names above the chats; a second tap shows every chat again. */
@Composable
internal fun projectFilter(names: List<String>, chosen: String?, onChoose: (String?) -> Unit) {
    if (names.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        names.forEach { name -> FilterChip(selected = name == chosen, label = { Text("📁 $name") },
            onClick = { onChoose(name.takeIf { it != chosen }) }) }
    }
}

/** Puts one chat in a project he picks or names, or takes it out. */
@Composable
internal fun projectDialog(session: ChatSession, known: List<String>, onChoose: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var name by remember { mutableStateOf(session.project) }
    val followed by produceState(emptyList<String>()) {
        value = withContext(Dispatchers.IO) {
            runCatching { ProjectTools.store(context).all().map { it.name } }.getOrDefault(emptyList())
        }
    }
    AlertDialog(onDismissRequest = onClose, title = { Text(tr("ضع المحادثة في مشروع")) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(tr("اسم المشروع")) })
                (known + followed).map(ChatProjects::clean).distinct().filter { it.isNotEmpty() }.forEach { option ->
                    TextButton(onClick = { name = option }) { Text("📁 $option") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onChoose(ChatProjects.clean(name)); onClose() }) { Text(tr("حفظ")) } },
        dismissButton = {
            if (session.project.isBlank()) TextButton(onClick = onClose) { Text(tr("إلغاء")) }
            else TextButton(onClick = { onChoose(""); onClose() }) { Text(tr("إخراج من المشروع")) }
        })
}

/** Writes the chat as a file and opens the phone's share sheet for it. */
internal fun exportChat(context: Context, session: ChatSession) {
    runCatching { shareOutput(context, ChatExport.write(context, session)) }
        .onFailure { Toast.makeText(context, tr("تعذّر تصدير المحادثة"), Toast.LENGTH_SHORT).show() }
}
