package org.ecangi.agent.cleanv2.components

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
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
import org.ecangi.agent.iaaa.whatsapp.WhatsAppOwnerApproval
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
    var businessNumber by remember { mutableStateOf("") }
    var pairingPublicKey by remember { mutableStateOf("") }
    var partial by remember { mutableStateOf(false) }
    var outgoingAvailable by remember { mutableStateOf(false) }
    var evidenceRef by remember { mutableStateOf("") }
    var history by remember { mutableStateOf(JSONArray()) }
    var analysis by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var project by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var lastAttempt by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    val idle = job == null
    val hasConversation = history.length() > 0 && recipientLoaded == recipient && sourceOrigin == url
    val canReply = hasConversation && WhatsAppActions.canReply(history, query, anchor)

    fun clearConversation() {
        history = JSONArray()
        anchor = ""
        businessNumber = ""
        recipientLoaded = ""
        sourceOrigin = ""
        draft = ""
        analysis = ""
        note = ""
        evidenceRef = ""
        partial = false
        outgoingAvailable = false
        status = ""
        lastAttempt = null
    }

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
                Text("يعرض البحث أحدث عشر مطابقات من الوارد ومحاولات الإرسال المسجلة منذ تحديث السجل.")
                OutlinedTextField(url, { clearConversation(); url = it.take(300) }, enabled = idle,
                    label = { Text("عنوان خادم HTTPS") })
                OutlinedTextField(readToken, { clearConversation(); readToken = it.take(200) }, enabled = idle,
                    label = { Text("رمز القراءة") }, visualTransformation = PasswordVisualTransformation())
                OutlinedTextField(sendToken, { clearConversation(); sendToken = it.take(200) }, enabled = idle,
                    label = { Text("رمز الإرسال") }, visualTransformation = PasswordVisualTransformation())
                TextButton(enabled = idle, onClick = { run {
                    pairingPublicKey = withContext(Dispatchers.IO) { WhatsAppOwnerApproval.publicKey() }
                } }) { Text("مفتاح تأكيد الإرسال العام") }
                if (pairingPublicKey.isNotBlank()) {
                    Text("سجّل هذا المفتاح العام لدى خادم نشاطك. لا تشارك رمز الإرسال.")
                    SelectionContainer { Text(pairingPublicKey) }
                }
                OutlinedTextField(recipient, {
                    clearConversation(); recipient = it.filter { c -> c in '0'..'9' }.take(20)
                }, enabled = idle, label = { Text("رقم المستلم مع رمز البلد") })
                OutlinedTextField(query, { clearConversation(); query = it.take(200) }, enabled = idle,
                    label = { Text("كلمة البحث") })
                TextButton(enabled = idle && recipient.length >= 5 && readToken.isNotBlank(), onClick = {
                    run {
                        clearConversation()
                        val result = gateway.post(url, "search", readToken,
                            JSONObject().put("from", recipient).put("query", query).put("conversation", true))
                        val loaded = WhatsAppActions.messages(result, recipient)
                        val nextAnchor = result.getString("anchor")
                        check(nextAnchor.length <= 512 && result.opt("partial") is Boolean &&
                            result.opt("outgoingAvailable") is Boolean)
                        partial = result.getBoolean("partial")
                        outgoingAvailable = result.getBoolean("outgoingAvailable")
                        anchor = nextAnchor
                        businessNumber = result.optString("businessNumberId")
                            .takeIf { it.matches(Regex("[0-9]{5,30}")) }.orEmpty()
                        history = loaded
                        recipientLoaded = recipient
                        sourceOrigin = url
                        status = when {
                            partial && history.length() == 0 -> "لا مطابقات ضمن الجزء المفحوص؛ البحث غير شامل."
                            history.length() == 0 -> "لا رسائل نصية مطابقة ضمن السجل المتاح."
                            else -> "نتائج البحث جاهزة."
                        }
                    }
                }) { Text("بحث") }
                if (recipientLoaded.isNotBlank()) {
                    if (partial) Text("نتائج جزئية؛ لم تُفحص أو تُعرض جميع الرسائل.")
                    if (!outgoingAvailable) Text("سجل محاولات الإرسال غير متاح لهذا الخادم.")
                }
                if (hasConversation) {
                    repeat(history.length()) { index ->
                        val item = history.getJSONObject(index)
                        val outbound = item.getString("direction") == "outbound"
                        val delivery = item.optString("delivery")
                        val reference = item.getString("id") + " / " + item.getString("direction") +
                            if (outbound) " / $delivery" else ""
                        Text(if (outbound) "محاولة صادرة: " + whatsAppSendStatus(delivery) else "رسالة واردة")
                        Text(item.getString("body"))
                        TextButton(enabled = idle, onClick = { evidenceRef = reference }) {
                            Text(if (evidenceRef == reference) "تم اختيار المصدر" else "اختر كمصدر للمعلومة")
                        }
                    }
                    OutlinedTextField(preference, { preference = it.take(300) }, enabled = idle,
                        label = { Text("تفضيلات الرد") })
                    if (!canReply) Text("لإعداد الرد، امسح مرشح البحث وافتح أحدث سياق للمحادثة.")
                    listOf(false, true).forEach { reply ->
                        TextButton(enabled = idle && (!reply || canReply), onClick = { run {
                            val input = WhatsAppActions.analysisInput(
                                history, preference, partial || !outgoingAvailable || query.isNotBlank(), anchor)
                            if (WhatsAppActions.approved(approvals, WhatsAppActions.ANALYZE, input)) {
                                val output = WhatsAppActions.analyze(ModelProviderFactory.create(context), input, reply)
                                if (reply) draft = output else analysis = output
                                status = "جاهز للمراجعة."
                            }
                        } }) { Text(if (reply) "اقترح مسودة" else "لخّص واستخرج الالتزامات") }
                    }
                    if (analysis.isNotEmpty()) Text(analysis)
                    OutlinedTextField(draft, { draft = it.take(4096) }, enabled = idle,
                        label = { Text("مسودة قابلة للتعديل") })
                    if (businessNumber.isBlank()) Text("لم يثبت معرّف نشاط الإرسال؛ لا يمكن الإرسال.")
                    TextButton(enabled = idle && canReply && businessNumber.isNotBlank() &&
                        sendToken.isNotBlank() && draft.isNotBlank(),
                        onClick = { run { dispatching ->
                            val payload = WhatsAppActions.draft(recipient, anchor, draft, WhatsAppGateway.origin(url))
                                .put("businessNumberId", businessNumber)
                            val approvedToken = sendToken
                            if (WhatsAppActions.approved(approvals, WhatsAppActions.SEND, payload)) {
                                val proof = withContext(Dispatchers.IO) {
                                    WhatsAppOwnerApproval.proof(payload.getString("businessNumberId"), payload)
                                }
                                val signed = JSONObject(payload.toString()).put("approval", proof)
                                lastAttempt = Triple(url, recipient, payload.getString("id"))
                                dispatching()
                                val sent = gateway.post(payload.getString("origin"), "send", approvedToken, signed)
                                status = whatsAppSendStatus(sent.getString("status"))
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
                    val safeNote = WhatsAppActions.safeText(note) == note
                    if (note.isNotBlank() && !safeNote) Text("أزل البيانات السرية قبل الحفظ.")
                    if (evidenceRef.isBlank()) Text("اختر رسالة كمصدر قبل حفظ المعلومة.")
                    val canSave = idle && note.isNotBlank() && evidenceRef.isNotBlank() && safeNote
                    TextButton(enabled = canSave, onClick = { run {
                        val value = "من واتساب للأعمال: $note [source: $evidenceRef]"
                        val args = JSONObject().put("key", "WhatsApp Business").put("value", value)
                        if (WhatsAppActions.approved(approvals, "remember", args)) {
                            val receipt = withContext(Dispatchers.IO) {
                                JSONObject(RememberNativeTool(memory).execute(args))
                            }
                            status = if (receipt.optString("status") == "saved") "حُفظت المعلومة."
                                else "لم تُحفظ المعلومة."
                        }
                    } }) { Text("راجع الحفظ في الذاكرة") }
                    OutlinedTextField(project, { project = it.take(120) }, enabled = idle,
                        label = { Text("اسم مشروع موجود") })
                    TextButton(enabled = canSave && project.isNotBlank(), onClick = { run {
                        val store = ProjectTools.store(context)
                        val target = withContext(Dispatchers.IO) { store.find(project) }
                        if (target == null) status = "لم أجد مشروعاً واحداً مطابقاً."
                        else {
                            val entry = "من واتساب للأعمال: $note [source: $evidenceRef]"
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
    "stale_conversation" -> "وصلت رسالة جديدة. أعد قراءة المحادثة وراجع الرد؛ لم يُرسل."
    "denied", "invalid_draft", "draft_conflict", "stopped" -> "لم يُرسل هذا الطلب."
    else -> "حالة الإرسال غير مؤكدة. تحقّق من واتساب؛ لن تُعاد تلقائياً."
}
