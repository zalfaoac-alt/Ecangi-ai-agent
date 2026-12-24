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
    f.text + when (f.status) {
        FactStore.Status.PROVISIONAL -> "  (غير مؤكَّد / unconfirmed)"
        FactStore.Status.CONTRADICTED -> "  (⚠️ يتعارض مع معلومة مؤكدة / conflicts with a confirmed fact)"
        FactStore.Status.SUPERSEDED -> "  (استُبدل / superseded)"
        FactStore.Status.CONFIRMED -> ""
    } + if (f.history.isEmpty()) "" else "\n   سابقاً: " + f.history.reversed().joinToString(" ← ") { it.text }

internal fun backupStatus(folder: String?, hasPass: Boolean): String = when {
    folder == null -> backupStatus(null)
    !hasPass -> "⚠️ لا تُكتب أي نسخة قبل وضع كلمة سر للنسخة.\nNo backup is written until you set a backup passphrase."
    else -> "تُحفظ نسختان مشفّرتان بالتناوب (A وB) في المجلد الذي اخترته.\nEncrypted backup slots A and B alternate in your chosen folder.\nتشمل الحقائق والمحادثات والمشاريع والملاحظات، لا حالة تشغيل المهام. / Includes facts, chats, projects and notes, not running task state."
}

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
    // C3: the same authority rules as the chat; disagreeing confirmed records are shown together for the owner to settle.
    val authority = remember(version) { org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority.resolve(facts) }
    var editing by remember { mutableStateOf<String?>(null) }
    var factWriteFailed by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var newLine by remember { mutableStateOf("") }
    var showTrash by remember { mutableStateOf(false) }
    var folder by remember { mutableStateOf(MemoryBackup.folder(context)?.toString()) }
    var pass by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var deleteArmed by remember { mutableStateOf(false) }
    var hasPass by remember { mutableStateOf(MemoryBackup.hasPassphrase(context)) }
    var restorePending by remember { mutableStateOf(MemoryBackup.restorePending(context)) }
    var cloud by remember { mutableStateOf(DeepMemory.cloudExtraction(context)) }
    var recovery by remember { mutableStateOf(false) }
    if (recovery) {
        recoveryScreen(onDismiss = { recovery = false; hasPass = MemoryBackup.hasPassphrase(context) })
        return
    }
    fun toast(t: String) = Toast.makeText(context, t, Toast.LENGTH_LONG).show()
    fun refresh() { version++ }
    fun factWriteApplied(saved: Boolean): Boolean {
        factWriteFailed = !saved
        if (saved) refresh()
        return saved
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching { MemoryBackup.setFolder(context, uri); folder = uri.toString() }
            .onSuccess { scope.launch { val ok = withContext(Dispatchers.IO) { runCatching { MemoryBackup.autoBackup(context) }.getOrDefault(false) }
                toast(if (ok) "تم الحفظ / Saved" else "اختير المجلد؛ ضع كلمة سر للنسخة / Folder set; now set a passphrase") } }
            .onFailure { toast("تعذّر اختيار المجلد / Folder failed") }
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { MemoryBackup.restore(context, uri, pass.toCharArray().takeIf { it.isNotEmpty() }) } }
            restorePending = MemoryBackup.restorePending(context)
            result.onSuccess {
                if (it == "No memory records to restore.") toast("الملف لا يحتوي على بيانات للاستعادة / No records to restore")
                else { toast("تمت الاستعادة / Restored ($it)"); activity?.recreate() }
            }.onFailure { e ->
                toast(if (restorePending) "الاستعادة غير مكتملة. اختر ملف النسخة نفسه للمتابعة. / ${e.message.orEmpty()}"
                    else if (e is org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) "لم تكتمل الاستعادة / ${e.message}"
                    else "كلمة السر خاطئة أو الملف غير صالح / Wrong passphrase or not an Eagle memory file")
            }
        }
    }

    @Composable
    fun FactRow(f: FactStore.Fact) {
        if (editing == f.id) {
            OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth())
            Row {
                TextButton(onClick = { if (factWriteApplied(store.update(f.id, draft, source = "owner") != null)) editing = null }) { Text("حفظ / Save") }
                TextButton(onClick = { editing = null }) { Text("إلغاء / Cancel") }
            }
            return
        }
        Text(factLine(f))
        val partners = authority.partners(f).filter { it.id != f.id }
        if (partners.isNotEmpty()) {
            Text("⚠️ " + (if (f.id in authority.possible) "قد يتعارض مع / May conflict with: " else "يتعارض مع / Conflicts with: ") +
                partners.joinToString(" / ") { "«${it.text}»" }, color = MaterialTheme.colorScheme.error)
            // Only his choice settles it: the others are kept as superseded history pointing to this record.
            TextButton(onClick = { factWriteApplied(store.settle(f.id, partners.map { it.id }) != null) }) {
                Text("هذا هو الصحيح / This one is right") }
        }
        Row {
            if (f.status == FactStore.Status.PROVISIONAL || f.status == FactStore.Status.CONTRADICTED)
                TextButton(onClick = { factWriteApplied(store.confirm(f.id)) }) { Text("تأكيد / Confirm") }
            TextButton(onClick = { editing = f.id; draft = f.text }) { Text("تعديل") }
            if (f.kind == FactStore.Kind.FACT) TextButton(onClick = { factWriteApplied(store.setKind(f.id, FactStore.Kind.PROFILE)) }) { Text("↑ للبطاقة") }
            else TextButton(onClick = { factWriteApplied(store.setKind(f.id, FactStore.Kind.FACT)) }) { Text("↓ من البطاقة") }
            TextButton(onClick = { factWriteApplied(store.trash(f.id)) }) { Text("سلة") }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("الذاكرة / Memory")
                if (factWriteFailed) Text(
                    "لم يُحفظ التغيير / Change not saved",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text("بطاقة التعريف — يقرؤها Eagle مع كل رسالة", style = MaterialTheme.typography.titleSmall)
                facts.filter { !it.trashed && it.kind == FactStore.Kind.PROFILE }.forEach { FactRow(it) }
                OutlinedTextField(newLine, { newLine = it }, Modifier.fillMaxWidth(), label = { Text("أضف سطراً / Add a line") })
                TextButton(onClick = {
                    if (newLine.isNotBlank() && factWriteApplied(
                        store.add(newLine, FactStore.Kind.PROFILE, source = "owner", status = FactStore.Status.CONFIRMED) != null
                    )) newLine = ""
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
                    TextButton(onClick = { factWriteApplied(store.restore(f.id)) }) { Text("استرجاع / Restore") }
                }
                Spacer(Modifier.height(12.dp))
                Text("النسخة على هاتفك / Backup", style = MaterialTheme.typography.titleSmall)
                if (restorePending) Text(
                    "الاستعادة غير مكتملة. أوقفنا النسخ التلقائي مؤقتًا؛ اختر ملف النسخة نفسه للمتابعة.\nRestore incomplete. Automatic backup is paused; choose the same backup file to resume.",
                    color = MaterialTheme.colorScheme.error
                ) else Text(backupStatus(folder, hasPass))
                if (org.ecangi.agent.iaaa.deepmemory.MemoryWriteHealth.problems().isNotEmpty())
                    Text("⚠️ " + androidx.compose.ui.res.stringResource(org.ecangi.agent.R.string.recovery_w_facts),
                        color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { recovery = true }) {
                    Text("🛟 " + androidx.compose.ui.res.stringResource(org.ecangi.agent.R.string.recovery_title)) }
                (store.damaged ?: if (org.ecangi.agent.cleanv2.ChatHistoryManager.unreadable || org.ecangi.agent.cleanv2.ChatHistoryManager.unwritable || org.ecangi.agent.iaaa.deepmemory.DeviceKey.lost) "x" else null)?.let { Text("⚠️ تعذّر فتح ملف الذاكرة؛ حُفظت نسخته جانباً. استعد من النسخة الاحتياطية. / Memory file damaged: restore from backup.", color = MaterialTheme.colorScheme.error) }
                // Phase 1 (storage authority): a lost or unavailable memory is said plainly, never shown as empty.
                if (org.ecangi.agent.iaaa.deepmemory.VaultInstaller.health == org.ecangi.agent.iaaa.deepmemory.VaultInstaller.Health.UNAVAILABLE)
                    Text("⚠️ قاعدة الذاكرة لا تفتح الآن، ولم يُستعمل أي بديل عنها. أعد تشغيل الهاتف، وإن بقيت المشكلة استعد من النسخة الاحتياطية.\nThe memory database cannot open; nothing is used in its place.",
                        color = MaterialTheme.colorScheme.error)
                val awaiting = remember(version) { org.ecangi.agent.iaaa.deepmemory.SecureJson.recordsAwaitingOwner() }
                if (org.ecangi.agent.iaaa.deepmemory.SecureJson.vaultDamaged || awaiting.isNotEmpty()) {
                    Text("⚠️ جزء من الذاكرة تلف فحُفظ جانباً كما هو. استعد من النسخة الاحتياطية، أو ابدأ هذا الجزء من جديد.\nPart of the memory was damaged and kept aside. Restore from a backup, or start that part afresh.",
                        color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { org.ecangi.agent.iaaa.deepmemory.VaultInstaller.acceptFreshStart(); refresh() }) {
                        Text("ابدأ من جديد (يبقى التالف محفوظاً) / Start afresh (damaged copy kept)") }
                }
                org.ecangi.agent.iaaa.deepmemory.SecureJson.setAside?.let { Text("⚠️ ملف ($it) كان تالفاً فحُفظ جانباً وبدأ من جديد. إن كان فيه ما يهمك استعد من النسخة الاحتياطية. / $it was damaged: kept aside, started fresh.", color = MaterialTheme.colorScheme.error) }
                // C2 (11): what was kept aside, for the owner to merge into his memory or delete for good.
                val kept = remember(version) { runCatching { org.ecangi.agent.iaaa.deepmemory.VaultQuarantine.list() }.getOrDefault(emptyList()) }
                var deleting by remember { mutableStateOf<org.ecangi.agent.iaaa.deepmemory.VaultQuarantine.Item?>(null) }
                if (kept.isNotEmpty()) {
                    Text("محفوظ جانباً (${kept.size}) — لا يُقرأ كذاكرة إلا إذا دمجته / Kept aside — never used unless you merge it")
                    kept.take(20).forEach { item ->
                        Text("• ${item.name} — ${org.ecangi.agent.iaaa.diag.Stamp.full(item.at)} — ${item.reason}")
                        Row {
                            TextButton(onClick = { scope.launch {
                                val r = withContext(Dispatchers.IO) { runCatching { MemoryBackup.importKept(context, item) } }
                                r.onSuccess { toast("دُمج في الذاكرة دون استبدال شيء / Merged, nothing replaced ($it)"); refresh() }
                                    .onFailure { e -> toast("لم يُدمج / Not merged: ${e.message.orEmpty()}") }
                            } }) { Text("دمج / Merge") }
                            TextButton(onClick = { deleting = item }) { Text("حذف نهائي / Delete") }
                        }
                    }
                }
                deleting?.let { item ->
                    AlertDialog(onDismissRequest = { deleting = null },
                        text = { Text("حذف ${item.name} المحفوظ جانباً نهائياً؟ لا يمكن التراجع. / Delete this kept copy for good? This cannot be undone.") },
                        confirmButton = { TextButton(onClick = {
                            runCatching { org.ecangi.agent.iaaa.deepmemory.VaultQuarantine.delete(item) }
                                .onFailure { e -> toast("لم يُحذف / Not deleted: ${e.message.orEmpty()}") }
                            deleting = null; refresh() }) { Text("حذف / Delete") } },
                        dismissButton = { TextButton(onClick = { deleting = null }) { Text("إلغاء / Cancel") } })
                }
                if (!hasPass) Text("ضع كلمة سر للنسخة الاحتياطية (8 أحرف على الأقل) واحفظها عندك: بدونها لا تُفتح النسخة على هاتف جديد. " +
                    "لا تُكتب أي نسخة قبل ذلك. / Set a backup passphrase first; keep it safe.")
                OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), label = { Text("كلمة سر النسخة / Backup passphrase") },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), singleLine = true)
                OutlinedTextField(pass2, { pass2 = it }, Modifier.fillMaxWidth(), label = { Text("أعد كتابتها / Repeat it") },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), singleLine = true)
                TextButton(enabled = pass.length >= 8 && pass == pass2, onClick = {
                    scope.launch { val ok = withContext(Dispatchers.IO) { runCatching { MemoryBackup.setPassphrase(context, pass.toCharArray()) }.getOrDefault(false) }
                        if (ok) { hasPass = true; withContext(Dispatchers.IO) { runCatching { MemoryBackup.autoBackup(context) } } }
                        toast(if (ok) "تم حفظ كلمة السر / Passphrase set" else "تعذّر / Failed") }
                }) { Text(if (hasPass) "تغيير كلمة السر / Change passphrase" else "حفظ كلمة السر / Set passphrase") }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("استخراج أذكى عبر DeepSeek (يُرسل رسالتك) / Smarter extraction via DeepSeek", Modifier.weight(1f))
                    Switch(checked = cloud, onCheckedChange = { DeepMemory.setCloudExtraction(context, it); cloud = it })
                }
                TextButton(onClick = { pickFolder.launch(null) }) { Text("اختيار المجلد / Choose folder") }
                if (folder != null) TextButton(onClick = {
                    scope.launch { val ok = withContext(Dispatchers.IO) { runCatching { MemoryBackup.autoBackup(context) }.getOrDefault(false) }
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
