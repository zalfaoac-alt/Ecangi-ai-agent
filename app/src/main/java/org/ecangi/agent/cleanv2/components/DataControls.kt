package org.ecangi.agent.cleanv2.components

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoDelete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.DataErasure
import org.ecangi.agent.cleanv2.ReadableCopy
import org.ecangi.agent.cleanv2.Retention
import org.ecangi.agent.cleanv2.tr

/** PRC-13, 14, 15: a readable copy of his data, how long the trash is kept, and deleting one kind of data for good. */
@Composable
internal fun dataControls() {
    val context = LocalContext.current
    opens(tr("نسخة مقروءة من بياناتي"), Icons.Default.Download, "settings-data-copy") { readableCopyDialog(it) }
    var days by remember { mutableStateOf(Retention.days(context)) }
    settingRow(Retention.title(days), Icons.Default.AutoDelete, "settings-retention") {
        days = Retention.next(days); Retention.set(context, days)
    }
    opens(tr("حذف بياناتي"), Icons.Default.DeleteForever, "settings-data-delete") { erasureDialog(it) }
}

@Composable
private fun readableCopyDialog(onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { place ->
        if (place != null) {
            working = true
            scope.launch {
                val done = withContext(Dispatchers.IO) { runCatching {
                    val data = ReadableCopy.gather(context)
                    ReadableCopy.write(data, checkNotNull(context.contentResolver.openOutputStream(place, "wt")))
                } }.isSuccess
                Toast.makeText(context, if (done) tr("حُفظت النسخة") else tr("لم تكتمل النسخة. لا تعتمد على هذا الملف، وحاول مرة أخرى."),
                    Toast.LENGTH_LONG).show()
                onClose()
            }
        }
    }
    AlertDialog(onDismissRequest = { if (!working) onClose() }, title = { Text(tr("نسخة مقروءة من بياناتي")) },
        text = { Text(tr("ملف مضغوط فيه محادثاتك وما يتذكره Eagle ومشاريعك والصفحات التي قرأها. " +
            "كل من يفتحه يستطيع قراءته، فاحفظه في مكان آمن. كلمات السر وأرقام البطاقات لا تدخل فيه.")) },
        confirmButton = {
            TextButton(enabled = !working, modifier = Modifier.testTag("data-copy-save").why(WhyNot.working(working)),
                onClick = { choose.launch("Eagle.zip") }) { Text(tr("اختر مكان الحفظ")) }
        },
        dismissButton = { TextButton(enabled = !working, modifier = Modifier.why(WhyNot.working(working)), onClick = onClose) { Text(tr("إلغاء")) } })
}

@Composable
private fun erasureDialog(onClose: () -> Unit) {
    var chosen by rememberSaveable { mutableStateOf<DataErasure.Area?>(null) }
    AlertDialog(onDismissRequest = onClose, title = { Text(tr("حذف بياناتي")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(tr("اختر ما تريد حذفه نهائيًا. ستُسأل مرة ثانية قبل الحذف."))
                DataErasure.Area.values().forEach { area ->
                    TextButton(onClick = { chosen = area }, modifier = Modifier.testTag("data-delete-" + area.name)) { Text(DataErasure.name(area)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } })
    chosen?.let { area -> eraseConfirm(area) { chosen = null } }
}

/** What goes, how much of it, and what stays, before anything is deleted. */
internal fun erasureWarning(area: DataErasure.Area, count: Int): String = DataErasure.name(area) + ": " + count + "\n\n" +
    tr("لا يمكن التراجع عن ذلك.") + " " + if (area == DataErasure.Area.FILES) tr("تبقى المحادثات، لكن ملفاتها لا تُفتح بعد ذلك.")
        else tr("تبقى في أي نسخة احتياطية قديمة تحتفظ بها.")

@Composable
private fun eraseConfirm(area: DataErasure.Area, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    var read by remember { mutableStateOf(false) }
    var count by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(area) {
        count = withContext(Dispatchers.IO) { DataErasure.count(context.applicationContext, area) }
        read = true
    }
    AlertDialog(onDismissRequest = { if (!working) onClose() }, title = { Text(tr("حذف نهائي")) },
        text = {
            Column {
                val many = count
                Text(when {
                    many != null -> erasureWarning(area, many)
                    read -> tr("لا يمكن قراءة هذه البيانات الآن، فلن يُحذف شيء.")
                    else -> tr("جارٍ التحميل…")
                })
                if (many != null && many > 0) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("data-delete-sure")
                    .toggleable(sure, enabled = !working, role = Role.Checkbox) { sure = it }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = sure, onCheckedChange = null)
                    Text(tr("نعم، أريد حذفها نهائيًا"))
                }
            }
        },
        confirmButton = {
            TextButton(enabled = sure && !working, modifier = Modifier.testTag("data-delete-confirm").why(WhyNot.first(
                working to WhyNot.WORKING, ((count ?: 0) == 0) to tr("لا يوجد شيء لحذفه"), !sure to tr("ضع علامة الموافقة أولًا"))), onClick = {
                working = true
                scope.launch {
                    val gone = withContext(Dispatchers.IO) { DataErasure.erase(context.applicationContext, area) }
                    Toast.makeText(context, if (gone) tr("حُذفت") else tr("لم يُحذف كل شيء. حاول مرة أخرى."), Toast.LENGTH_LONG).show()
                    onClose()
                    if (area == DataErasure.Area.CHATS) startAgain(context)
                }
            }) { Text(tr("احذف نهائيًا"), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(enabled = !working, modifier = Modifier.why(WhyNot.working(working)), onClick = onClose) { Text(tr("إلغاء")) } })
}

/** The deleted chat may still be the open one: the screen begins again with a new chat. */
private fun startAgain(context: android.content.Context) {
    context.packageManager.getLaunchIntentForPackage(context.packageName)?.component?.let {
        context.startActivity(android.content.Intent.makeRestartActivityTask(it)) }
}

/** Deletes one remembered thing from the trash of the memory, after asking. */
@Composable
internal fun eraseFactButton(words: String, erase: () -> Unit) {
    var asking by remember(words) { mutableStateOf(false) }
    TextButton(onClick = { asking = true }) { Text(tr("حذف نهائي")) }
    if (asking) AlertDialog(onDismissRequest = { asking = false }, title = { Text(tr("حذف نهائي")) },
        text = { Text(words + "\n\n" + tr("لا يمكن التراجع عن ذلك.")) },
        confirmButton = { TextButton(onClick = { asking = false; erase() }) { Text(tr("احذف نهائيًا"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text(tr("إلغاء")) } })
}
