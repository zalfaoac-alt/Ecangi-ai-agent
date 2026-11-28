package org.ecangi.agent.cleanv2.components

import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.VoiceReadinessCheck
import org.ecangi.agent.cleanv2.VoiceReadinessReport
import org.ecangi.agent.iaaa.diag.VoiceReadinessStore

/** One tap runs the diagnostic under the current settings. Copy and sharing are separate explicit actions. */
@Composable
internal fun VoiceReadinessDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val lifecycle = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<LifecycleOwner>().firstOrNull()?.lifecycle
    }
    var report by remember { mutableStateOf<VoiceReadinessReport?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var run by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val saved = withContext(Dispatchers.IO) { runCatching { VoiceReadinessStore.forApp(app).latest() }.getOrNull() }
        if (run == null && report == null) report = saved
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) run?.cancel() }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer); run?.cancel() }
    }
    AlertDialog(onDismissRequest = onClose, title = { Text("فحص جاهزية الصوت") }, text = {
        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
            Text("الفحص آلي ويستخدم بيانات اصطناعية. اختبار إدخال الصوت إلى محرّك Android يعمل فقط إذا أكّد النظام كتم الميكروفون.")
            TextButton(enabled = !busy, onClick = {
                busy = true
                notice = null
                run = scope.launch {
                    try {
                        val checked = VoiceReadinessCheck.run(app)
                        report = checked
                        val saved = withContext(Dispatchers.IO) { runCatching { VoiceReadinessStore.forApp(app).save(checked) } }
                        notice = if (saved.isSuccess) "حُفظت النتيجة في صحة إيجل." else "التقرير متاح للنسخ. تعذّر حفظه في صحة إيجل."
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        notice = "تعذّر إكمال الفحص. فيك تكمّل بالكتابة."
                    } finally {
                        busy = false
                    }
                }
            }) { Text("شغّل فحص الصوت") }
            if (busy) Text("عم نفحص إعدادات ومحركات الصوت…")
            notice?.let { Text(it) }
            report?.let { value ->
                Text(value.summary(), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(value.text()))
                    notice = "نُسخ تقرير الصوت."
                }) { Text("انسخ تقرير الصوت") }
                TextButton(onClick = {
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, value.text()), "مشاركة تقرير الصوت"))
                }) { Text("شارك تقرير الصوت") }
                value.rows.forEach { row ->
                    Text("${row.status} · ${row.check.label} ${row.languageTag.orEmpty()}",
                        Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
                    Text(buildString {
                        append("${row.evidence.label} · ${row.finding.label}")
                        row.actualTag?.let { append(" · ${value.localeLabel(row)}: $it") }
                        row.code?.let { append(" · الرمز: $it") }
                        row.advice?.let { append("\n${it.label}") }
                    }, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onClose) { Text("إغلاق") } })
}
