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
    var note by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { LocalRecognition.check(context) { local = it } }
    AlertDialog(onDismissRequest = onClose, title = { Text("الصوت / Voice") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(VoiceSettings.label(rec, local), style = MaterialTheme.typography.bodySmall)
                Row {
                    FilterChip(rec == Recognition.LOCAL, { rec = Recognition.LOCAL; VoiceSettings.setRecognition(context, rec) }, { Text("على الهاتف") })
                    Spacer(Modifier.width(8.dp))
                    FilterChip(rec == Recognition.CLOUD, { rec = Recognition.CLOUD; VoiceSettings.setRecognition(context, rec) }, { Text("عبر Google") })
                }
                if (rec == Recognition.LOCAL && local == false) TextButton(onClick = {
                    note = if (LocalRecognition.download(context)) "طلبت من الهاتف تحميل العربية؛ قد يأخذ دقائق." else "هذا الهاتف لا يسمح بتحميلها من هنا."
                }) { Text("تحميل العربية للهاتف") }
                if (note.isNotBlank()) Text(note)
                Spacer(Modifier.height(8.dp))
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
                TextButton(onClick = {
                    context.startActivity(android.content.Intent(context, org.ecangi.agent.voice.live.MainActivity::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    onClose()
                }) { Text("محادثة صوتية مباشرة (Gemini Live)") }
                Spacer(Modifier.height(8.dp))
                Text("قياسات هذا الهاتف", style = MaterialTheme.typography.titleSmall)
                Text(VoiceMetrics.summary(context), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("إغلاق") } })
}
