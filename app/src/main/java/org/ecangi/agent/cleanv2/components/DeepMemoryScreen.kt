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
internal fun factLine(f: FactStore.Fact): String {
    val status = when (f.status) {
        FactStore.Status.PROVISIONAL -> "مؤقتة، غير مؤكدة"
        FactStore.Status.CONTRADICTED -> "متعارضة، تنتظر تأكيدك"
        FactStore.Status.SUPERSEDED -> "قديمة، استُبدلت"
        FactStore.Status.CONFIRMED -> "مؤكدة"
    }
    val origin = when (f.source) {
        "owner" -> "من كلام المالك أو تعديله"
        "owner-words" -> "مستخرجة محلياً من كلام المالك"
        "notes" -> "من ملاحظات سبق حفظها"
        "model" -> "مستنتجة بواسطة النموذج"
        else -> "المصدر غير محدد"
    }
    val history = if (f.history.isEmpty()) "" else "\n   سابقاً: " + f.history.reversed().joinToString(" ← ") { it.text }
    return "${f.text}\n   الحالة: $status | المصدر: $origin$history"
}

internal fun backupStatus(folder: String?, hasPass: Boolean): String = when {
    folder == null -> backupStatus(null)
    !hasPass -> "⚠️ لا تُكتب أي نسخة قبل وضع كلمة سر للنسخة.\nNo backup is written until you set a backup passphrase."
    else -> "يحاول Eagle حفظ نسخة مشفّرة (Eagle-memory.eagle) بعد كل رد في المجلد الذي اخترته.\nThis does not confirm that a copy was written."
}

internal fun backupStatus(folder: String?): String =
    if (folder == null) "لم تختر مجلداً بعد: الذاكرة محفوظة داخل الهاتف فقط.\nNo backup folder yet."
    else "المجلد محدد لمحاولة الحفظ بعد كل رد.\nA configured folder does not confirm a successful backup."

internal fun factAvailability(loaded: Boolean, writable: Boolean): String = when {
    !loaded -> "تعذّر فتح الذاكرة. هذا لا يعني أنها فارغة."
    !writable -> "هذه نسخة مقروءة فقط من الذاكرة. التعديل متوقف حتى استعادة سجلها."
    else -> ""
}

/** The owner's view of Eagle's memory: profile card, facts, trash, backup folder and restore. */
@Composable
fun DeepMemoryScreen(onDismiss: () -> Unit) {
    val activity = LocalContext.current as? Activity
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val store = remember(context) { DeepMemory.facts(context) }
    var version by remember { mutableStateOf(0) }
    val snapshot = remember(version) { runCatching { store.all(includeTrashed = true) }.getOrNull() }
    val writable = remember(version) { snapshot != null && runCatching { store.healthy() }.getOrDefault(false) }
    val facts = snapshot.orEmpty()
    var editing by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var newLine by remember { mutableStateOf("") }
    var showTrash by remember { mutableStateOf(false) }
    var folder by remember { mutableStateOf(MemoryBackup.folder(context)?.toString()) }
    var pass by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var deleteArmed by remember { mutableStateOf(false) }
    var hasPass by remember { mutableStateOf(MemoryBackup.hasPassphrase(context)) }
    var cloud by remember { mutableStateOf(DeepMemory.cloudExtraction(context)) }
    fun toast(t: String) = Toast.makeText(context, t, Toast.LENGTH_LONG).show()
    fun refresh() { version++ }
    fun applyFactChange(work: () -> Boolean): Boolean {
        val saved = writable && runCatching(work).getOrDefault(false)
        if (saved) refresh() else toast("تعذّر حفظ التغيير في الذاكرة / Memory change not saved")
        return saved
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching { MemoryBackup.setFolder(context, uri); folder = uri.toString() }
            .onSuccess { scope.launch { val ok = withContext(Dispatchers.IO) { runCatching { MemoryBackup.autoBackup(context, force = true) }.getOrDefault(false) }
                toast(if (ok) "تم حفظ نسخة مشفّرة والتحقق منها / Verified backup saved"
                    else if (!hasPass) "اختير المجلد؛ ضع كلمة سر للنسخة / Set a backup passphrase"
                    else "تعذّر حفظ نسخة جديدة / No verified backup was saved") } }
            .onFailure { toast("تعذّر اختيار المجلد / Folder failed") }
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { MemoryBackup.restore(context, uri, pass.toCharArray().takeIf { it.isNotEmpty() }) } }
            result.onSuccess { toast("تمت الاستعادة / Restored ($it)"); activity?.recreate() }
                .onFailure { e -> toast(if (e is org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) "تعذّر إكمال الاستعادة؛ راجع حالة الذاكرة / Restore could not be completed"
                    else "كلمة السر خاطئة أو الملف غير صالح / Wrong passphrase or not an Eagle memory file") }
        }
    }

    @Composable
    fun FactRow(f: FactStore.Fact) {
        if (writable && editing == f.id) {
            OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth())
            Row {
                TextButton(onClick = { if (applyFactChange { store.update(f.id, draft, source = "owner") != null }) editing = null }) { Text("حفظ / Save") }
                TextButton(onClick = { editing = null }) { Text("إلغاء / Cancel") }
            }
            return
        }
        Text(factLine(f))
        if (!writable) return
        Row {
            if (f.status == FactStore.Status.PROVISIONAL || f.status == FactStore.Status.CONTRADICTED)
                TextButton(onClick = { applyFactChange { store.confirm(f.id) } }) { Text("تأكيد / Confirm") }
            TextButton(onClick = { editing = f.id; draft = f.text }) { Text("تعديل") }
            if (f.kind == FactStore.Kind.FACT) TextButton(onClick = { applyFactChange { store.setKind(f.id, FactStore.Kind.PROFILE) } }) { Text("↑ للبطاقة") }
            else TextButton(onClick = { applyFactChange { store.setKind(f.id, FactStore.Kind.FACT) } }) { Text("↓ من البطاقة") }
            TextButton(onClick = { applyFactChange { store.trash(f.id) } }) { Text("سلة") }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("الذاكرة / Memory") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                MemoryDisclosureBanner()
                val availability = factAvailability(snapshot != null, writable)
                if (availability.isNotEmpty()) Text(availability, color = MaterialTheme.colorScheme.error)
                if (snapshot != null) {
                    Text("بطاقة التعريف — يقرؤها Eagle مع كل رسالة", style = MaterialTheme.typography.titleSmall)
                    facts.filter { !it.trashed && it.kind == FactStore.Kind.PROFILE }.forEach { FactRow(it) }
                    if (writable) {
                        OutlinedTextField(newLine, { newLine = it }, Modifier.fillMaxWidth(), label = { Text("أضف سطراً / Add a line") })
                        TextButton(onClick = {
                            if (org.ecangi.agent.iaaa.deepmemory.SecretFilter.isSecret(newLine))
                                toast("لا تُحفظ الأسرار / Secrets are not stored")
                            else if (newLine.isNotBlank() && applyFactChange {
                                store.add(newLine, FactStore.Kind.PROFILE, source = "owner", status = FactStore.Status.CONFIRMED) != null
                            }) newLine = ""
                        }) { Text("إضافة / Add") }
                    }
                    Spacer(Modifier.height(12.dp))
                    val remembered = facts.filter { !it.trashed && it.kind == FactStore.Kind.FACT }.sortedByDescending { it.updated }
                    Text("ما يتذكره (${remembered.size})", style = MaterialTheme.typography.titleSmall)
                    remembered.take(200).forEach { FactRow(it) }
                    Spacer(Modifier.height(12.dp))
                    val trashed = facts.filter { it.trashed }
                    TextButton(onClick = { showTrash = !showTrash }) { Text("سلة المحذوفات (${trashed.size})") }
                    if (showTrash) trashed.forEach { f ->
                        Text(factLine(f))
                        if (writable) TextButton(onClick = { applyFactChange { store.restore(f.id) } }) { Text("استرجاع / Restore") }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("النسخة على هاتفك / Backup", style = MaterialTheme.typography.titleSmall)
                Text(backupStatus(folder, hasPass))
                Text("تشمل النسخة الحقائق والمحادثات والملخصات والمشاريع، لا المهام أو إعدادات التطبيق. " +
                    "النسخ الجديدة لا تستبدل الأقدم؛ احتفظ بكلمات سر النسخ التي تريد استعادتها.")
                if (org.ecangi.agent.cleanv2.ChatHistoryManager.unreadable || org.ecangi.agent.iaaa.deepmemory.DeviceKey.lost)
                    Text("تعذّر فتح ملف محفوظ. هذا لا يعني أن الذاكرة فارغة. / Saved data could not be opened.", color = MaterialTheme.colorScheme.error)
                org.ecangi.agent.iaaa.deepmemory.SecureJson.setAside?.let { Text("⚠️ ملف ($it) كان تالفاً فحُفظ جانباً وبدأ من جديد. إن كان فيه ما يهمك استعد من النسخة الاحتياطية. / $it was damaged: kept aside, started fresh.", color = MaterialTheme.colorScheme.error) }
                if (!hasPass) Text("ضع كلمة سر للنسخة الاحتياطية (8 أحرف على الأقل) واحفظها عندك: بدونها لا تُفتح النسخة على هاتف جديد. " +
                    "لا تُكتب أي نسخة قبل ذلك. / Set a backup passphrase first; keep it safe.")
                OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), label = { Text("كلمة سر النسخة / Backup passphrase") },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), singleLine = true)
                OutlinedTextField(pass2, { pass2 = it }, Modifier.fillMaxWidth(), label = { Text("أعد كتابتها / Repeat it") },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), singleLine = true)
                TextButton(enabled = pass.length >= 8 && pass == pass2, onClick = {
                    scope.launch { val ok = withContext(Dispatchers.IO) { runCatching { MemoryBackup.setPassphrase(context, pass.toCharArray()) }.getOrDefault(false) }
                        if (ok) { hasPass = true; withContext(Dispatchers.IO) { runCatching { MemoryBackup.autoBackup(context, force = true) } } }
                        toast(if (ok) "تم حفظ كلمة السر / Passphrase set" else "تعذّر / Failed") }
                }) { Text(if (hasPass) "تغيير كلمة السر / Change passphrase" else "حفظ كلمة السر / Set passphrase") }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("استخراج أذكى عبر DeepSeek (يُرسل رسالتك) / Smarter extraction via DeepSeek", Modifier.weight(1f))
                    Switch(checked = cloud, onCheckedChange = { DeepMemory.setCloudExtraction(context, it); cloud = it })
                }
                TextButton(onClick = { pickFolder.launch(null) }) { Text("اختيار المجلد / Choose folder") }
                if (folder != null) TextButton(onClick = {
                    scope.launch { val ok = withContext(Dispatchers.IO) { runCatching { MemoryBackup.autoBackup(context, force = true) }.getOrDefault(false) }
                        toast(if (ok) "تم الحفظ / Saved" else "تعذّر الحفظ / Save failed") }
                }) { Text("احفظ الآن / Save now") }
                if (folder != null && hasPass) TextButton(onClick = {
                    if (!deleteArmed) { deleteArmed = true; toast("اضغط مرة ثانية لحذف النسخ القديمة المقروءة / Tap again to delete the old readable copies") }
                    else scope.launch { val n = withContext(Dispatchers.IO) { runCatching { MemoryBackup.deleteReadable(context) }.getOrDefault(0) }
                        deleteArmed = false; toast("حُذف $n ملف / $n file(s) deleted") }
                }) { Text("حذف النسخ القديمة المقروءة (.json/.md) / Delete old readable copies") }
                TextButton(onClick = { pickFile.launch(arrayOf("application/octet-stream", "application/json", "*/*")) }) {
                    Text("استعادة من ملف (اكتب كلمة السر أولاً) / Restore (type the passphrase first)") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق / Close") } }
    )
}
