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
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.erased
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope

/** One fact as the owner reads it, with its earlier wordings. */
internal fun factLine(f: FactStore.Fact): String =
    f.text + when (f.status) {
        FactStore.Status.PROVISIONAL -> tr("  (غير مؤكَّد)")
        FactStore.Status.CONTRADICTED -> tr("  (⚠️ يتعارض مع معلومة مؤكدة)")
        FactStore.Status.SUPERSEDED -> tr("  (استُبدل)")
        FactStore.Status.CONFIRMED -> ""
    } + if (f.history.isEmpty()) "" else tr("\n   سابقاً: ") + f.history.reversed().joinToString(" ← ") { it.text }

internal fun backupStatus(folder: String?, hasPass: Boolean): String = when {
    folder == null -> backupStatus(null)
    !hasPass -> tr("⚠️ لا تُكتب أي نسخة قبل وضع كلمة سر للنسخة.")
    else -> tr("تُحفظ نسختان مشفّرتان بالتناوب (A وB) في المجلد الذي اخترته. تشمل الحقائق والمحادثات والمشاريع والملاحظات، لا حالة تشغيل المهام.")
}

internal fun backupStatus(folder: String?): String =
    if (folder == null) tr("لم تختر مجلداً بعد: الذاكرة محفوظة داخل الهاتف فقط.")
    else tr("تُحفظ نسخة بعد كل رد في المجلد الذي اخترته.")

/** The owner's view of Eagle's memory: profile card, facts, trash, backup folder and restore. */
@Composable
fun DeepMemoryScreen(onDismiss: () -> Unit) {
    val activity = LocalContext.current as? Activity
    val context = LocalContext.current.applicationContext
    val scope = rememberMainScope()
    val store = remember(context) { DeepMemory.facts(context) }
    var version by remember { mutableStateOf(0) }
    val facts = remember(version) { store.all(includeTrashed = true).filterNot { it.erased } }
    // C3: the same authority rules as the chat; disagreeing confirmed records are shown together for the owner to
    // settle.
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
    var topics by remember { mutableStateOf(false) }
    var skills by remember { mutableStateOf(false) }
    if (skills) skillsDialog(context) { skills = false }
    if (topics) topicsDialog(context) { topics = false }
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
            .onSuccess { scope.launch { val ok = offMain { runCatching { MemoryBackup.autoBackup(context) }
                .getOrDefault(false) }
                toast(if (ok) tr("تم الحفظ") else tr("اختير المجلد؛ ضع كلمة سر للنسخة")) } }
            .onFailure { toast(tr("تعذّر اختيار المجلد")) }
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val result = offMain { runCatching { MemoryBackup.restore(context, uri, pass.toCharArray().takeIf {
                it.isNotEmpty() }) } }
            restorePending = MemoryBackup.restorePending(context)
            result.onSuccess {
                if (it == MemoryBackup.EMPTY_RESTORE_RESULT) toast(tr("الملف لا يحتوي على بيانات للاستعادة"))
                else { toast(RestoreWords.done(it)); activity?.recreate() }
            }.onFailure { e ->
                toast(if (restorePending) tr("الاستعادة غير مكتملة. اختر ملف النسخة نفسه للمتابعة. %s",
                    RestoreWords.failed(e.message))
                    else if (e is org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) tr(
                        "لم تكتمل الاستعادة: %s", RestoreWords.failed(e.message))
                    else tr("كلمة السر خاطئة أو الملف غير صالح"))
            }
        }
    }

    @Composable
    fun FactRow(f: FactStore.Fact) {
        if (editing == f.id) {
            OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth())
            Row {
                TextButton(onClick = { if (
                    factWriteApplied(store.update(f.id, draft, source = "owner") != null)) editing = null }) {
                    Text(tr("حفظ")) }
                TextButton(onClick = { editing = null }) { Text(tr("إلغاء")) }
            }
            return
        }
        Text(factLine(f))
        val partners = authority.partners(f).filter { it.id != f.id }
        if (partners.isNotEmpty()) {
            Text("⚠️ " + (if (f.id in authority.possible) tr("قد يتعارض مع: ") else tr("يتعارض مع: ")) +
                partners.joinToString(" / ") { "«${it.text}»" }, color = MaterialTheme.colorScheme.error, modifier =
                    Modifier.announced())
            // Only his choice settles it: the others are kept as superseded history pointing to this record.
            TextButton(onClick = { factWriteApplied(store.settle(f.id, partners.map { it.id }) != null) }) {
                Text(tr("هذا هو الصحيح")) }
        }
        Row {
            if (f.status == FactStore.Status.PROVISIONAL || f.status == FactStore.Status.CONTRADICTED)
                TextButton(onClick = { factWriteApplied(store.confirm(f.id)) }) { Text(tr("تأكيد")) }
            TextButton(onClick = { editing = f.id; draft = f.text }) { Text(tr("تعديل")) }
            if (likesLine(f)) Unit
            else if (f.kind == FactStore.Kind.FACT) TextButton(
                onClick = { factWriteApplied(store.setKind(f.id, FactStore.Kind.PROFILE)) }) { Text(tr("↑ للبطاقة")) }
            else TextButton(onClick = { factWriteApplied(store.setKind(f.id, FactStore.Kind.FACT)) }) {
                Text(tr("↓ من البطاقة")) }
            TextButton(onClick = { factWriteApplied(store.trash(f.id)) }) { Text(tr("سلة")) }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(tr("الذاكرة"))
                if (factWriteFailed) Text(
                    tr("لم يُحفظ التغيير"),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                , modifier = Modifier.announced())
            }
        },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                memorySwitch(context)
                meaningRow(context)
                TextButton(onClick = { topics = true }) { Text(tr("مواضيعنا وأين وصلنا")) }
                TextButton(onClick = { skills = true }) { Text(tr("مهارات تعلّمها Eagle")) }
                preferencesCard(facts, store, ::factWriteApplied) { FactRow(it) }
                Text(tr("بطاقة التعريف — يقرؤها Eagle مع كل رسالة"), style = MaterialTheme.typography.titleSmall)
                facts.filter { !it.trashed && it.kind == FactStore.Kind.PROFILE && !likesLine(it) }.forEach {
                    FactRow(it) }
                OutlinedTextField(newLine, { newLine = it }, Modifier.fillMaxWidth(), label = { Text(tr("أضف سطراً")) })
                TextButton(onClick = {
                    if (newLine.isNotBlank() && factWriteApplied(
                        store.add(newLine, FactStore.Kind.PROFILE, source = "owner", status =
                            FactStore.Status.CONFIRMED) != null
                    )) newLine = ""
                }) { Text(tr("إضافة")) }
                Spacer(Modifier.height(12.dp))
                val remembered = facts.filter { !it.trashed && it.kind == FactStore.Kind.FACT }.sortedByDescending {
                    it.updated }
                Text(tr("ما يتذكره (%s)", remembered.size), style = MaterialTheme.typography.titleSmall)
                factList(remembered) { FactRow(it) }
                Spacer(Modifier.height(12.dp))
                val trashed = facts.filter { it.trashed }
                TextButton(onClick = { showTrash = !showTrash }) { Text(tr("سلة المحذوفات (%s)", trashed.size)) }
                if (showTrash && trashed.isEmpty()) Text(tr("السلة فارغة."))
                if (showTrash) trashed.forEach { f ->
                    Text(f.text)
                    Row {
                        TextButton(onClick = { factWriteApplied(store.restore(f.id)) }) { Text(tr("استرجاع")) }
                        eraseFactButton(f.text) { factWriteApplied(store.erase(listOf(f.id))) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(tr("النسخة على هاتفك"), style = MaterialTheme.typography.titleSmall)
                if (restorePending) Text(
                    tr("الاستعادة غير مكتملة. أوقفنا النسخ التلقائي مؤقتًا؛ اختر ملف النسخة نفسه للمتابعة."),
                    color = MaterialTheme.colorScheme.error
                , modifier = Modifier.announced()) else Text(backupStatus(folder, hasPass))
                if (org.ecangi.agent.iaaa.deepmemory.MemoryWriteHealth.problems().isNotEmpty())
                    Text("⚠️ " + androidx.compose.ui.res.stringResource(org.ecangi.agent.R.string.recovery_w_facts),
                        color = MaterialTheme.colorScheme.error, modifier = Modifier.announced())
                TextButton(onClick = { recovery = true }) {
                    Text("🛟 " + androidx.compose.ui.res.stringResource(org.ecangi.agent.R.string.recovery_title)) }
                (store.damaged ?: if (org.ecangi.agent.cleanv2.ChatHistoryManager.unreadable ||
                    org.ecangi.agent.cleanv2.ChatHistoryManager.unwritable ||
                    org.ecangi.agent.iaaa.deepmemory.DeviceKey.lost) "x" else null)?.let {
                    Text(tr("⚠️ تعذّر فتح ملف الذاكرة؛ حُفظت نسخته جانباً. استعد من النسخة الاحتياطية."), color =
                    MaterialTheme.colorScheme.error, modifier = Modifier.announced()) }
                // Phase 1 (storage authority): a lost or unavailable memory is said plainly, never shown as empty.
                if (org.ecangi.agent.iaaa.deepmemory.VaultInstaller.health == org.ecangi.agent.iaaa.deepmemory.VaultInstaller.Health.UNAVAILABLE)
                    Text(tr("⚠️ قاعدة الذاكرة لا تفتح الآن، ولم يُستعمل أي بديل عنها. أعد تشغيل الهاتف، وإن بقيت المشكلة استعد من النسخة الاحتياطية."),
                        color = MaterialTheme.colorScheme.error, modifier = Modifier.announced())
                val awaiting = remember(version) { org.ecangi.agent.iaaa.deepmemory.SecureJson.recordsAwaitingOwner() }
                if (org.ecangi.agent.iaaa.deepmemory.SecureJson.vaultDamaged || awaiting.isNotEmpty()) {
                    Text(tr("⚠️ جزء من الذاكرة تلف فحُفظ جانباً كما هو. استعد من النسخة الاحتياطية، أو ابدأ هذا الجزء من جديد."),
                        color = MaterialTheme.colorScheme.error, modifier = Modifier.announced())
                    TextButton(onClick = { org.ecangi.agent.iaaa.deepmemory.VaultInstaller.acceptFreshStart()
                        refresh() }) {
                        Text(tr("ابدأ من جديد (يبقى التالف محفوظاً)")) }
                }
                org.ecangi.agent.iaaa.deepmemory.SecureJson.setAside?.let {
                    Text(tr("⚠️ الملف (%s) كان تالفاً فحُفظ جانباً وبدأ من جديد. إن كان فيه ما يهمك فاستعد من النسخة الاحتياطية.", it),
                    color = MaterialTheme.colorScheme.error, modifier = Modifier.announced()) }
                // C2 (11): what was kept aside, for the owner to merge into his memory or delete for good.
                val kept = remember(version) { runCatching { org.ecangi.agent.iaaa.deepmemory.VaultQuarantine.list() }
                    .getOrDefault(emptyList()) }
                var deleting by remember { mutableStateOf<org.ecangi.agent.iaaa.deepmemory.VaultQuarantine.Item?>(
                    null) }
                if (kept.isNotEmpty()) {
                    Text(tr("محفوظ جانباً (%s) — لا يُقرأ كذاكرة إلا إذا دمجته", kept.size))
                    kept.take(20).forEach { item ->
                        Text("• ${item.name} — ${org.ecangi.agent.iaaa.diag.Stamp.full(item.at)} — ${RestoreWords.aside(item.reason)}")
                        Row {
                            TextButton(onClick = { scope.launch {
                                val r = offMain { runCatching { MemoryBackup.importKept(context, item) } }
                                r.onSuccess { toast(tr("دُمج في الذاكرة دون استبدال شيء.")); refresh() }
                                    .onFailure { toast(tr("لم يُدمج، وبقي محفوظاً جانباً.")) }
                            } }) { Text(tr("دمج")) }
                            TextButton(onClick = { deleting = item }) { Text(tr("حذف نهائي")) }
                        }
                    }
                }
                deleting?.let { item ->
                    AlertDialog(onDismissRequest = { deleting = null },
                        text = { Text(tr("حذف %s المحفوظ جانباً نهائياً؟ لا يمكن التراجع.", item.name)) },
                        confirmButton = { TextButton(onClick = {
                            runCatching { org.ecangi.agent.iaaa.deepmemory.VaultQuarantine.delete(item) }
                                .onFailure { toast(tr("لم يُحذف. أعد المحاولة.")) }
                            deleting = null; refresh() }) { Text(tr("حذف")) } },
                        dismissButton = { TextButton(onClick = { deleting = null }) { Text(tr("إلغاء")) } })
                }
                if (!hasPass) Text(tr("ضع كلمة سر للنسخة الاحتياطية (8 أحرف على الأقل) واحفظها عندك: بدونها لا تُفتح النسخة على هاتف جديد. لا تُكتب أي نسخة قبل ذلك."))
                OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), label = { Text(tr("كلمة سر النسخة")) },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), singleLine =
                        true)
                OutlinedTextField(pass2, { pass2 = it }, Modifier.fillMaxWidth(), label = { Text(tr("أعد كتابتها")) },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), singleLine =
                        true)
                TextButton(enabled = pass.length >= 8 && pass == pass2, modifier =
                    Modifier.why(WhyNot.first((pass.length < 8) to tr("كلمة السر 8 أحرف على الأقل."),
                    (pass != pass2) to tr("كلمتا السر غير متطابقتين."))), onClick = {
                    scope.launch { val ok = offMain {
                        runCatching { MemoryBackup.setPassphrase(context, pass.toCharArray()) }.getOrDefault(false) }
                        if (ok) { hasPass = true; offMain { runCatching { MemoryBackup.autoBackup(context) } } }
                        toast(if (ok) tr("تم حفظ كلمة السر") else tr("تعذّر")) }
                }) { Text(if (hasPass) tr("تغيير كلمة السر") else tr("حفظ كلمة السر")) }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(tr("الحفظ بالمعنى: بعد الجواب يقرأ العقل نفسه رسالتك ويدوّن ما يهم"), Modifier.weight(1f))
                    Switch(checked = cloud, onCheckedChange = { DeepMemory.setCloudExtraction(context, it)
                        cloud = it },
                        modifier = Modifier.named(tr("الحفظ بالمعنى: بعد الجواب يقرأ العقل نفسه رسالتك ويدوّن ما يهم")))
                }
                TextButton(onClick = { pickFolder.launch(null) }) { Text(tr("اختيار المجلد")) }
                if (folder != null) TextButton(onClick = {
                    scope.launch { val ok = offMain { runCatching { MemoryBackup.autoBackup(context) }.getOrDefault(
                        false) }
                        toast(if (ok) tr("تم الحفظ") else tr("تعذّر الحفظ")) }
                }) { Text(tr("احفظ الآن")) }
                if (folder != null && hasPass) TextButton(onClick = {
                    if (!deleteArmed) { deleteArmed = true; toast(tr("اضغط مرة ثانية لحذف النسخ القديمة المقروءة")) }
                    else scope.launch { val n = offMain { runCatching { MemoryBackup.deleteReadable(context) }
                        .getOrDefault(0) }
                        deleteArmed = false; toast(tr("عدد الملفات المحذوفة: %s", n)) }
                }) { Text(tr("حذف النسخ القديمة المقروءة (.json/.md)")) }
                TextButton(onClick = { pickFile.launch(arrayOf("application/octet-stream", "application/json",
                    "*/*")) }) {
                    Text(tr("استعادة من ملف (اكتب كلمة السر أولاً)")) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("إغلاق")) } }
    )
}
