package org.ecangi.agent.cleanv2.components

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.ChatExport
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.rememberExport
import org.ecangi.agent.cleanv2.shareOutput
import org.ecangi.agent.cleanv2.tr
import java.io.File

/** What leaves the phone when he shares this chat, said before anything leaves it. */
internal fun sharingNotice(session: ChatSession): String {
    val summary = ChatExport.summary(session)
    return listOfNotNull(
        tr("ستخرج نسخة مكتوبة من هذه المحادثة: %s رسالة. من يستلمها يستطيع قراءتها كلها ونقلها إلى غيره.", summary.messages),
        if (summary.hidden == 0) null else tr("أُخفيت كلمات سر أو أرقام حساسة في %s رسالة.", summary.hidden),
        if (summary.files == 0) null else tr("الملفات نفسها لا تُرسل، بل أسماؤها فقط (%s).", summary.files),
    ).joinToString("\n\n")
}

/** Share a chat, or keep it as a file: he sees what goes out and may leave the file names out. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun shareChatDialog(session: ChatSession, onClose: () -> Unit) {
    val context = LocalContext.current
    val notice = remember(session) { sharingNotice(session) }
    val hasFiles = remember(session) { ChatExport.summary(session).files > 0 }
    var names by remember { mutableStateOf(true) }
    val save = rememberExport(context.applicationContext) { said ->
        Toast.makeText(context, said, Toast.LENGTH_SHORT).show()
        onClose()
    }
    fun written(then: (File) -> Unit) {
        runCatching { then(ChatExport.write(context.applicationContext, session, names)) }
            .onFailure { Toast.makeText(context, tr("تعذّر تصدير المحادثة"), Toast.LENGTH_SHORT).show() }
    }
    AlertDialog(onDismissRequest = onClose, title = { Text(tr("مشاركة المحادثة")) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text(notice, Modifier.testTag("eagle-share-notice"))
                if (hasFiles) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(names, role = Role.Checkbox) { names = it }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = names, onCheckedChange = null)
                    Text(tr("اذكر أسماء الملفات"))
                }
            }
        },
        confirmButton = {
            FlowRow {
                TextButton(onClick = { written { save(it) } }) { Text(tr("حفظ على الهاتف")) }
                TextButton(onClick = { written { shareOutput(context, it); onClose() } }) { Text(tr("مشاركة")) }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(tr("إلغاء")) } })
}
