package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.LocalRecognition
import org.ecangi.agent.cleanv2.VoiceMetrics
import org.ecangi.agent.cleanv2.VoiceSttCapabilities
import org.ecangi.agent.cleanv2.VoiceReadinessReport
import org.ecangi.agent.cleanv2.VoiceSettings
import org.ecangi.agent.cleanv2.VoiceSettings.Answer
import org.ecangi.agent.cleanv2.VoiceSettings.Recognition

/** Voice choices and the measurements taken on this phone (nothing invented: only what was measured here). */
@Composable
fun VoiceSettingsDialog(onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var rec by remember { mutableStateOf(VoiceSettings.recognition(context)) }
    var answer by remember { mutableStateOf(VoiceSettings.answer(context)) }
    var cutIn by remember { mutableStateOf(VoiceSettings.cutIn(context)) }
    var local by remember { mutableStateOf<Boolean?>(null) }
    var language by remember { mutableStateOf(VoiceSettings.language(context)) }
    var approveCloud by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var showReadiness by remember { mutableStateOf(false) }
    LaunchedEffect(language, showReadiness) {
        if (!showReadiness) {
            val pack = VoiceSttCapabilities.query(context, language.recognitionTag).rows(language.recognitionTag).last()
            local = when (pack.status) {
                VoiceReadinessReport.Status.PASS -> true
                VoiceReadinessReport.Status.FAIL, VoiceReadinessReport.Status.UNSUPPORTED -> false
                else -> null
            }
        }
    }
    if (showReadiness) {
        VoiceReadinessDialog { showReadiness = false }
        return
    }
    AlertDialog(onDismissRequest = onClose, title = { Text("الصوت / Voice") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(VoiceSettings.label(rec, local), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { showReadiness = true }) { Text("فحص جاهزية الصوت") }
                Row {
                    FilterChip(rec == Recognition.LOCAL, { rec = Recognition.LOCAL; VoiceSettings.setRecognition(context, rec) }, { Text("على الهاتف") })
                    Spacer(Modifier.width(8.dp))
                    FilterChip(rec == Recognition.CLOUD, { if (rec != Recognition.CLOUD) approveCloud = true }, { Text("عبر Google") })
                }
                if (rec == Recognition.LOCAL && local != true) TextButton(onClick = {
                    note = if (LocalRecognition.download(context, language.recognitionTag)) "طلبت من الهاتف تحميل اللغة؛ قد يأخذ دقائق." else "هذا الهاتف لا يسمح بتحميلها من هنا."
                }) { Text("تحميل اللغة للهاتف") }
                if (note.isNotBlank()) Text(note)
                Spacer(Modifier.height(8.dp))
                Text("لغة المحادثة")
                VoiceSettings.Language.entries.chunked(2).forEach { group ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        group.forEach { option ->
                            FilterChip(language == option, {
                                language = option
                                local = null
                                VoiceSettings.setLanguage(context, option)
                            }, { Text(option.label) })
                        }
                    }
                }
                Text("الأجوبة المسموعة")
                Row {
                    FilterChip(answer == Answer.FULL, { answer = Answer.FULL; VoiceSettings.setAnswer(context, answer) }, { Text("كاملة") })
                    Spacer(Modifier.width(8.dp))
                    FilterChip(answer == Answer.SHORT, { answer = Answer.SHORT; VoiceSettings.setAnswer(context, answer) }, { Text("مختصرة") })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("أقاطع إيجل وهو يتكلّم", Modifier.weight(1f))
                    Switch(cutIn, { cutIn = it; VoiceSettings.setCutIn(context, it) })
                }
                Spacer(Modifier.height(8.dp))
                Text("قياسات هذا الهاتف", style = MaterialTheme.typography.titleSmall)
                Text(VoiceMetrics.summary(context), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("إغلاق") } })
    if (approveCloud) AlertDialog(
        onDismissRequest = { approveCloud = false },
        title = { Text("التعرّف عبر الإنترنت") },
        text = { Text("هالخيار بيرسل صوت الميكروفون لمزوّد التعرّف على الكلام أثناء الاستماع. فيك ترجع لخيار على الهاتف بأي وقت.") },
        confirmButton = { TextButton(onClick = {
            rec = Recognition.CLOUD
            VoiceSettings.setRecognition(context, rec)
            approveCloud = false
        }) { Text("موافق، فعّل التعرّف عبر الإنترنت") } },
        dismissButton = { TextButton(onClick = { approveCloud = false }) { Text("إلغاء") } }
    )
}
