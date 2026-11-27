package org.ecangi.agent.cleanv2.components

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup

/** One fact as the owner reads it, with its earlier wordings. */
internal fun factLine(f: FactStore.Fact): String =
    f.text + if (f.history.isEmpty()) "" else "\n   سابقاً: " + f.history.reversed().joinToString(" ← ") { it.text }

internal fun backupStatus(folder: String?): String =
    if (folder == null) "لم تختر مجلداً بعد: الذاكرة محفوظة داخل الهاتف فقط.\nNo backup folder yet."
    else "تُحفظ نسخة بعد كل رد في المجلد الذي اخترته.\nA copy is written after every answer."

/** The owner's view of Eagle's memory: profile card, facts, trash, backup folder and restore. */
@Composable
fun DeepMemoryScreen(onDismiss: () -> Unit) {
    val activity = LocalContext.current as? Activity
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val store = remember(context) { DeepMemory.facts(context) }
    var version by remember { mutableStateOf(0) }
    val facts = remember(version) { store.all(includeTrashed = true) }
    var editing by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var newLine by remember { mutableStateOf("") }
    var showTrash by remember { mutableStateOf(false) }
    var folder by remember { mutableStateOf(MemoryBackup.folder(context)?.toString()) }
    fun toast(t: String) = Toast.makeText(context, t, Toast.LENGTH_LONG).show()
    fun refresh() { version++ }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching { MemoryBackup.setFolder(context, uri); folder = uri.toString() }
            .onSuccess { scope.launch { withContext(Dispatchers.IO) { runCatching { MemoryBackup.autoBackup(context) } }; toast("تم الحفظ / Saved") } }
            .onFailure { toast("تعذّر اختيار المجلد / Folder failed") }
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { MemoryBackup.restore(context, uri) } }
            result.onSuccess { toast("تمت الاستعادة / Restored ($it)"); activity?.recreate() }
                .onFailure { toast("الملف غير صالح / Not an Eagle memory file") }
        }
    }

    @Composable
    fun FactRow(f: FactStore.Fact) {
        if (editing == f.id) {
            OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth())
            Row {
                TextButton(onClick = { store.update(f.id, draft, source = "owner"); editing = null; refresh() }) { Text("حفظ / Save") }
                TextButton(onClick = { editing = null }) { Text("إلغاء / Cancel") }
            }
            return
        }
        Text(factLine(f))
        Row {
            TextButton(onClick = { editing = f.id; draft = f.text }) { Text("تعديل") }
            if (f.kind == FactStore.Kind.FACT) TextButton(onClick = { store.setKind(f.id, FactStore.Kind.PROFILE); refresh() }) { Text("↑ للبطاقة") }
            else TextButton(onClick = { store.setKind(f.id, FactStore.Kind.FACT); refresh() }) { Text("↓ من البطاقة") }
            TextButton(onClick = { store.trash(f.id); refresh() }) { Text("سلة") }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("الذاكرة / Memory") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text("بطاقة التعريف — يقرؤها Eagle مع كل رسالة", style = MaterialTheme.typography.titleSmall)
                facts.filter { !it.trashed && it.kind == FactStore.Kind.PROFILE }.forEach { FactRow(it) }
                OutlinedTextField(newLine, { newLine = it }, Modifier.fillMaxWidth(), label = { Text("أضف سطراً / Add a line") })
                TextButton(onClick = {
                    if (store.add(newLine, FactStore.Kind.PROFILE, source = "owner") == null && newLine.isNotBlank()) toast("لا تُحفظ الأسرار / Secrets are not stored")
                    newLine = ""; refresh()
                }) { Text("إضافة / Add") }
                Spacer(Modifier.height(12.dp))
                val remembered = facts.filter { !it.trashed && it.kind == FactStore.Kind.FACT }.sortedByDescending { it.updated }
                Text("ما يتذكره (${remembered.size})", style = MaterialTheme.typography.titleSmall)
                remembered.take(200).forEach { FactRow(it) }
                Spacer(Modifier.height(12.dp))
                val trashed = facts.filter { it.trashed }
                TextButton(onClick = { showTrash = !showTrash }) { Text("سلة المحذوفات (${trashed.size})") }
                if (showTrash) trashed.forEach { f ->
                    Text(f.text)
                    TextButton(onClick = { store.restore(f.id); refresh() }) { Text("استرجاع / Restore") }
                }
                Spacer(Modifier.height(12.dp))
                Text("النسخة على هاتفك / Backup", style = MaterialTheme.typography.titleSmall)
                Text(backupStatus(folder))
                TextButton(onClick = { pickFolder.launch(null) }) { Text("اختيار المجلد / Choose folder") }
                if (folder != null) TextButton(onClick = {
                    scope.launch { val ok = withContext(Dispatchers.IO) { runCatching { MemoryBackup.autoBackup(context) }.getOrDefault(false) }
                        toast(if (ok) "تم الحفظ / Saved" else "تعذّر الحفظ / Save failed") }
                }) { Text("احفظ الآن / Save now") }
                TextButton(onClick = { pickFile.launch(arrayOf("application/json", "*/*")) }) { Text("استعادة من ملف / Restore") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق / Close") } }
    )
}
