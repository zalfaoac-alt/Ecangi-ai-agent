package org.ecangi.agent.cleanv2.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatDeletion
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.tr

/** What he is asked before anything is deleted: how much, that it cannot be undone, and what stays. */
internal fun deletionWarning(chats: List<ChatSession>): String =
    (if (chats.size == 1) tr("ستُحذف المحادثة «%s» وكل رسائلها (%s).", chats.single().title, chats.single().messages.size)
    else tr("ستُحذف كل المحادثات الموجودة في السلة (%s).", chats.size)) + "\n\n" +
        tr("لا يمكن التراجع عن ذلك. يُحذف أيضًا ملخصها وما بقي منها في البحث. " +
            "تبقى الملفات التي أنشأها Eagle والأشياء التي طلبت منه تذكّرها. وتبقى المحادثة في أي نسخة احتياطية قديمة تحتفظ بها.")

/** Asks, deletes for good, and reports the chats that are gone; [onFailed] when the phone could not save. */
@Composable
internal fun deleteChatsDialog(
    chats: List<ChatSession>, onGone: (List<ChatSession>) -> Unit, onFailed: () -> Unit, onClose: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = { if (!working) onClose() },
        title = { Text(tr("حذف نهائي")) },
        text = { Text(deletionWarning(chats)) },
        confirmButton = {
            TextButton(enabled = !working, modifier = Modifier.testTag("eagle-chat-delete-confirm").why(WhyNot.working(working)), onClick = {
                working = true
                scope.launch {
                    val gone = withContext(Dispatchers.IO) { runCatching { ChatDeletion.forGood(context, chats) }.getOrNull() }
                    if (gone.isNullOrEmpty()) onFailed() else onGone(gone)
                    onClose()
                }
            }) { Text(tr("احذف نهائيًا"), color = MaterialTheme.colorScheme.error, modifier = Modifier.announced()) }
        },
        dismissButton = { TextButton(enabled = !working, modifier = Modifier.why(WhyNot.working(working)), onClick = onClose) { Text(tr("إلغاء")) } })
}
