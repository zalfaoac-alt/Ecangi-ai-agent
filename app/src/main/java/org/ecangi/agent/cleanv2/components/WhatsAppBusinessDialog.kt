package org.ecangi.agent.cleanv2.components

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.cleanv2.StopController
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.projects.ProjectTools
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.tools.RememberNativeTool
import org.ecangi.agent.iaaa.whatsapp.WhatsAppActions
import org.ecangi.agent.iaaa.whatsapp.WhatsAppGateway
import org.json.JSONArray
import org.json.JSONObject

/** The owner workspace keeps connector credentials, correspondence and draft edits in memory. */
@Composable
internal fun WhatsAppBusinessDialog(
    context: Context,
    approvals: SessionToolApproval,
    stop: StopController,
    memory: SovereignMemory,
    onClose: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val gateway = remember { WhatsAppGateway() }
    var job by remember { mutableStateOf<Job?>(null) }
    var url by remember { mutableStateOf("") }
    var readToken by remember { mutableStateOf("") }
    var sendToken by remember { mutableStateOf("") }
    var recipient by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var preference by remember { mutableStateOf("") }
    var recipientLoaded by remember { mutableStateOf("") }
    var sourceOrigin by remember { mutableStateOf("") }
    var anchor by remember { mutableStateOf("") }
    var history by remember { mutableStateOf(JSONArray()) }
    var analysis by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var project by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var lastAttempt by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    val idle = job == null
    val hasConversation = history.length() > 0 && recipientLoaded == recipient && sourceOrigin == url

    fun run(action: suspend (() -> Unit) -> Unit) {
        if (job != null) return
        var dispatched = false
        job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                ScreenPolicy.stoppable {
                    action { dispatched = true }
                }
            } catch (cancelled: CancellationException) {
                status = if (dispatched) "توقفت العملية. حالة الإرسال غير مؤكدة." else "توقفت العملية."
                throw cancelled
            } catch (_: Exception) {
                status = if (dispatched) "تعذّر تأكيد الإرسال. تحقّق من واتساب." else "تعذّر إكمال العملية."
            } finally {
                stop.remove("whatsapp-business")
                job = null
            }
        }
        stop.register("whatsapp-business") { job?.cancel() }
        job?.start()
    }

    DisposableEffect(Unit) { onDispose { job?.cancel(); stop.remove("whatsapp-business") } }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("واتساب للأعمال") },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        confirmButton = { TextButton(onClick = onClose) { Text("إغلاق") } },
        dismissButton = { if (!idle) TextButton(onClick = { job?.cancel() }) { Text("إيقاف") } },
        text = {
            Column(Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState())) {
                Text("يعرض البحث الرسائل النصية الواردة منذ الربط. تظهر أحدث عشر مطابقات.")
                OutlinedTextField(url, { url = it.take(300) }, enabled = idle, label = { Text("عنوان خادم HTTPS") })
                OutlinedTextField(readToken, { readToken = it.take(200) }, enabled = idle,
                    label = { Text("رمز القراءة") }, visualTransformation = PasswordVisualTransformation())
                OutlinedTextField(sendToken, { sendToken = it.take(200) }, enabled = idle,
                    label = { Text("رمز الإرسال") }, visualTransformation = PasswordVisualTransformation())
                OutlinedTextField(recipient, { recipient = it.filter { c -> c in '0'..'9' }.take(20) }, enabled = idle,
                    label = { Text("رقم المستلم مع رمز البلد") })
                OutlinedTextField(query, { query = it.take(200) }, enabled = idle, label = { Text("كلمة البحث") })
                TextButton(enabled = idle && recipient.length >= 5 && readToken.isNotBlank(), onClick = {
                    run {
                        history = JSONArray()
                        anchor = ""
                        draft = ""
                        analysis = ""
                        note = ""
                        val result = gateway.post(url, "search", readToken,
                            JSONObject().put("from", recipient).put("query", query))
                        history = WhatsAppActions.messages(result, recipient)
                        recipientLoaded = recipient
                        sourceOrigin = url
                        anchor = result.optString("anchor")
                        status = if (history.length() == 0) "لا رسائل نصية مطابقة." else "نتائج البحث جاهزة."
                    }
                }) { Text("بحث") }
                if (hasConversation) {
                    repeat(history.length()) { index -> Text(history.getJSONObject(index).getString("body")) }
                    OutlinedTextField(preference, { preference = it.take(300) }, enabled = idle,
                        label = { Text("تفضيلات الرد") })
                    listOf(false, true).forEach { reply ->
                        TextButton(enabled = idle, onClick = { run {
                            val input = WhatsAppActions.analysisInput(history, preference)
                            if (WhatsAppActions.approved(approvals, WhatsAppActions.ANALYZE, input)) {
                                val output = WhatsAppActions.analyze(ModelProviderFactory.create(context), input, reply)
                                if (reply) draft = output else analysis = output
                                status = "جاهز للمراجعة."
                            }
                        } }) { Text(if (reply) "اقترح مسودة" else "لخّص واستخرج الالتزامات") }
                    }
                    if (analysis.isNotEmpty()) Text(analysis)
                    OutlinedTextField(draft, { draft = it.take(4096) }, enabled = idle, label = { Text("مسودة قابلة للتعديل") })
                    TextButton(enabled = idle && anchor.isNotBlank() && sendToken.isNotBlank() && draft.isNotBlank(),
                        onClick = { run { dispatching ->
                            val payload = WhatsAppActions.draft(recipient, anchor, draft)
                            if (WhatsAppActions.approved(approvals, WhatsAppActions.SEND, payload)) {
                                lastAttempt = Triple(url, recipient, payload.getString("id"))
                                dispatching()
                                status = whatsAppSendStatus(gateway.post(url, "send", sendToken, payload).getString("status"))
                            } else status = "تم رفض الإرسال."
                        } }) { Text("راجع الإرسال") }
                    lastAttempt?.takeIf { it.first == url && it.second == recipient }?.let { attempt ->
                        TextButton(enabled = idle && sendToken.isNotBlank(), onClick = { run {
                            val receipt = gateway.post(url, "status", sendToken, JSONObject().put("id", attempt.third))
                            status = whatsAppSendStatus(receipt.getString("status"))
                        } }) { Text("تحقّق من حالة آخر رسالة") }
                    }
                    OutlinedTextField(note, { note = it.take(2400) }, enabled = idle,
                        label = { Text("معلومة أو التزام تختاره للحفظ") })
                    TextButton(enabled = idle && note.isNotBlank(), onClick = { run {
                        val args = JSONObject().put("key", "WhatsApp Business").put("value", "من واتساب للأعمال: $note")
                        if (WhatsAppActions.approved(approvals, "remember", args)) {
                            val receipt = withContext(Dispatchers.IO) { JSONObject(RememberNativeTool(memory).execute(args)) }
                            status = if (receipt.optString("status") == "saved") "حُفظت المعلومة." else "لم تُحفظ المعلومة."
                        }
                    } }) { Text("راجع الحفظ في الذاكرة") }
                    OutlinedTextField(project, { project = it.take(120) }, enabled = idle, label = { Text("اسم مشروع موجود") })
                    TextButton(enabled = idle && note.isNotBlank() && project.isNotBlank(), onClick = { run {
                        val store = ProjectTools.store(context)
                        val target = withContext(Dispatchers.IO) { store.find(project) }
                        if (target == null) status = "لم أجد مشروعاً واحداً مطابقاً."
                        else {
                            val entry = "من واتساب للأعمال: $note"
                            val args = JSONObject().put("project", target.name).put("entry", entry)
                            if (WhatsAppActions.approved(approvals, WhatsAppActions.COMMITMENT, args)) {
                                val saved = withContext(Dispatchers.IO) { store.addEntry(target.id, "action", entry) }
                                status = if (saved != null) "حُفظ الالتزام كإجراء معلّق." else "لم يُحفظ الالتزام."
                            }
                        }
                    } }) { Text("راجع إضافة الالتزام إلى المشروع") }
                }
                if (status.isNotBlank()) Text(status)
            }
        }
    )
}

internal fun whatsAppSendStatus(code: String): String = when (code) {
    "sent" -> "أرسل واتساب الرسالة. التسليم لم يتأكد بعد."
    "delivered" -> "أكّد واتساب تسليم الرسالة."
    "read" -> "أكّد واتساب قراءة الرسالة."
    "failed" -> "أبلغ واتساب عن فشل الرسالة."
    "not_found" -> "لا توجد محاولة مسجلة لهذه الرسالة."
    "accepted" -> "قبل واتساب الرسالة. لم يُتحقّق بعد من التسليم."
    "already_accepted" -> "سبق أن قبل واتساب هذه الرسالة."
    "template_required" -> "انتهت نافذة الرد النصي. يلزم قالب معتمد."
    "denied", "invalid_draft", "draft_conflict", "stopped" -> "لم يُرسل هذا الطلب."
    else -> "حالة الإرسال غير مؤكدة. تحقّق من واتساب؛ لن تُعاد تلقائياً."
}
