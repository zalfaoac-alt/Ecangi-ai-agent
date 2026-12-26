package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr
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
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.cleanv2.StopController
import org.ecangi.agent.iaaa.promises.CommitmentWhatsApp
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
    fun label(id: Int, vararg values: Any) = context.getString(id, *values)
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
                status = if (dispatched) label(R.string.wa_cancel_unknown) else label(R.string.wa_cancelled)
                throw cancelled
            } catch (_: Exception) {
                status = if (dispatched) label(R.string.wa_send_unknown_error) else label(R.string.wa_operation_failed)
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
        title = { Text(label(R.string.wa_title)) },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        confirmButton = { TextButton(onClick = onClose) { Text(label(R.string.wa_close)) } },
        dismissButton = { if (!idle) TextButton(onClick = { job?.cancel() }) { Text(label(R.string.wa_stop)) } },
        text = {
            Column(Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState())) {
                Text(label(R.string.wa_coverage))
                OutlinedTextField(url, { clearConversation(); url = it.take(300) }, enabled = idle, modifier = Modifier.why(WhyNot.working(!idle)),
                    label = { Text(label(R.string.wa_server)) })
                OutlinedTextField(readToken, { clearConversation(); readToken = it.take(200) }, enabled = idle, modifier = Modifier.why(WhyNot.working(!idle)),
                    label = { Text(label(R.string.wa_read_token)) }, visualTransformation = PasswordVisualTransformation())
                OutlinedTextField(sendToken, { clearConversation(); sendToken = it.take(200) }, enabled = idle, modifier = Modifier.why(WhyNot.working(!idle)),
                    label = { Text(label(R.string.wa_send_token)) }, visualTransformation = PasswordVisualTransformation())
                TextButton(enabled = idle, modifier = Modifier.why(WhyNot.working(!idle)), onClick = { run {
                    pairingPublicKey = withContext(Dispatchers.IO) { WhatsAppOwnerApproval.publicKey() }
                } }) { Text(label(R.string.wa_public_key)) }
                if (pairingPublicKey.isNotBlank()) {
                    Text(label(R.string.wa_key_help))
                    SelectionContainer { Text(pairingPublicKey) }
                }
                OutlinedTextField(recipient, {
                    clearConversation(); recipient = it.filter { c -> c in '0'..'9' }.take(20)
                }, enabled = idle, modifier = Modifier.why(WhyNot.working(!idle)), label = { Text(label(R.string.wa_recipient)) })
                OutlinedTextField(query, { clearConversation(); query = it.take(200) }, enabled = idle, modifier = Modifier.why(WhyNot.working(!idle)),
                    label = { Text(label(R.string.wa_query)) })
                TextButton(enabled = idle && recipient.length >= 5 && readToken.isNotBlank(), modifier = Modifier.why(WhyNot.first(!idle to WhyNot.WORKING, (recipient.length < 5) to tr("اكتب رقم المحادثة أولاً."), readToken.isBlank() to tr("ضع رمز القراءة أولاً."))), onClick = {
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
                        CommitmentWhatsApp.offer(context,
                            listOf(WhatsAppGateway.origin(url), businessNumber, recipient), loaded)
                        status = when {
                            partial && history.length() == 0 -> label(R.string.wa_partial_empty)
                            history.length() == 0 -> label(R.string.wa_no_matches)
                            else -> label(R.string.wa_search_ready)
                        }
                    }
                }) { Text(label(R.string.wa_search)) }
                if (recipientLoaded.isNotBlank()) {
                    if (partial) Text(label(R.string.wa_partial))
                    if (!outgoingAvailable) Text(label(R.string.wa_outgoing_unavailable))
                }
                if (hasConversation) {
                    repeat(history.length()) { index ->
                        val item = history.getJSONObject(index)
                        val outbound = item.getString("direction") == "outbound"
                        val delivery = item.optString("delivery")
                        val reference = item.getString("id") + " / " + item.getString("direction") +
                            if (outbound) " / $delivery" else ""
                        Text(if (outbound) label(R.string.wa_outbound, label(whatsAppSendStatus(delivery)))
                            else label(R.string.wa_inbound))
                        Text(item.getString("body"))
                        TextButton(enabled = idle, modifier = Modifier.why(WhyNot.working(!idle)), onClick = { evidenceRef = reference }) {
                            Text(label(if (evidenceRef == reference) R.string.wa_source_chosen else R.string.wa_choose_source))
                        }
                    }
                    OutlinedTextField(preference, { preference = it.take(300) }, enabled = idle, modifier = Modifier.why(WhyNot.working(!idle)),
                        label = { Text(label(R.string.wa_reply_preferences)) })
                    if (!canReply) Text(label(R.string.wa_reply_context))
                    listOf(false, true).forEach { reply ->
                        TextButton(enabled = idle && (!reply || canReply), modifier = Modifier.why(WhyNot.first(!idle to WhyNot.WORKING, (reply && !canReply) to tr("اعرض المحادثة أولاً؛ الرد ممكن خلال 24 ساعة من آخر رسالة وصلتك."))), onClick = { run {
                            val input = WhatsAppActions.analysisInput(
                                history, preference, partial || !outgoingAvailable || query.isNotBlank(), anchor)
                            if (WhatsAppActions.approved(approvals, WhatsAppActions.ANALYZE, input)) {
                                val output = WhatsAppActions.analyze(ModelProviderFactory.create(context), input, reply)
                                if (reply) draft = output else analysis = output
                                status = label(R.string.wa_ready_review)
                            }
                        } }) { Text(label(if (reply) R.string.wa_draft_suggest else R.string.wa_summarize)) }
                    }
                    if (analysis.isNotEmpty()) Text(analysis)
                    OutlinedTextField(draft, { draft = it.take(4096) }, enabled = idle, modifier = Modifier.why(WhyNot.working(!idle)),
                        label = { Text(label(R.string.wa_draft)) })
                    if (businessNumber.isBlank()) Text(label(R.string.wa_business_unverified))
                    TextButton(enabled = idle && canReply && businessNumber.isNotBlank() &&
                        sendToken.isNotBlank() && draft.isNotBlank(), modifier = Modifier.why(WhyNot.first(!idle to WhyNot.WORKING, !canReply to tr("اعرض المحادثة أولاً؛ الرد ممكن خلال 24 ساعة من آخر رسالة وصلتك."), businessNumber.isBlank() to tr("اكتب رقم الأعمال أولاً."), sendToken.isBlank() to tr("ضع رمز الإرسال أولاً."), draft.isBlank() to tr("اكتب الرسالة أولاً."))),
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
                                status = label(whatsAppSendStatus(sent.getString("status")))
                            } else status = label(R.string.wa_send_denied)
                        } }) { Text(label(R.string.wa_review_send)) }
                    lastAttempt?.takeIf { it.first == url && it.second == recipient }?.let { attempt ->
                        TextButton(enabled = idle && sendToken.isNotBlank(), modifier = Modifier.why(WhyNot.first(!idle to WhyNot.WORKING, sendToken.isBlank() to tr("ضع رمز الإرسال أولاً."))), onClick = { run {
                            val receipt = gateway.post(url, "status", sendToken, JSONObject().put("id", attempt.third))
                            status = label(whatsAppSendStatus(receipt.getString("status")))
                        } }) { Text(label(R.string.wa_check_last)) }
                    }
                    OutlinedTextField(note, { note = it.take(2400) }, enabled = idle, modifier = Modifier.why(WhyNot.working(!idle)),
                        label = { Text(label(R.string.wa_note)) })
                    val safeNote = WhatsAppActions.safeText(note) == note
                    if (note.isNotBlank() && !safeNote) Text(label(R.string.wa_remove_private))
                    if (evidenceRef.isBlank()) Text(label(R.string.wa_source_required))
                    val canSave = idle && note.isNotBlank() && evidenceRef.isNotBlank() && safeNote
                    TextButton(enabled = canSave, modifier = Modifier.why(WhyNot.first(!idle to WhyNot.WORKING, note.isBlank() to tr("اكتب الملاحظة أولاً."), evidenceRef.isBlank() to tr("اختر الرسالة التي تستند إليها أولاً."), !safeNote to tr("لا تُحفظ الأسرار والرموز في الملاحظات."))), onClick = { run {
                        val value = "${label(R.string.wa_note_prefix)} $note [source: $evidenceRef]"
                        val args = JSONObject().put("key", "WhatsApp Business").put("value", value)
                        if (WhatsAppActions.approved(approvals, "remember", args)) {
                            val receipt = withContext(Dispatchers.IO) {
                                JSONObject(RememberNativeTool(memory).execute(args))
                            }
                            status = if (receipt.optString("status") == "saved") label(R.string.wa_saved)
                                else label(R.string.wa_not_saved)
                        }
                    } }) { Text(label(R.string.wa_review_memory)) }
                    OutlinedTextField(project, { project = it.take(120) }, enabled = idle, modifier = Modifier.why(WhyNot.working(!idle)),
                        label = { Text(label(R.string.wa_project_name)) })
                    TextButton(enabled = canSave && project.isNotBlank(), modifier = Modifier.why(WhyNot.first(!idle to WhyNot.WORKING, !canSave to tr("أكمل الملاحظة أعلاه أولاً."), project.isBlank() to tr("اكتب اسم المشروع أولاً."))), onClick = { run {
                        val store = ProjectTools.store(context)
                        val target = withContext(Dispatchers.IO) { store.find(project) }
                        if (target == null) status = label(R.string.wa_project_missing)
                        else {
                            val entry = "${label(R.string.wa_note_prefix)} $note [source: $evidenceRef]"
                            val args = JSONObject().put("project", target.name).put("entry", entry)
                            if (WhatsAppActions.approved(approvals, WhatsAppActions.COMMITMENT, args)) {
                                val saved = withContext(Dispatchers.IO) { store.addEntry(target.id, "action", entry) }
                                status = label(if (saved != null) R.string.wa_commitment_saved else R.string.wa_commitment_not_saved)
                            }
                        }
                    } }) { Text(label(R.string.wa_review_commitment)) }
                }
                if (status.isNotBlank()) Text(status)
            }
        }
    )
}

internal fun whatsAppSendStatus(code: String): Int = when (code) {
    "sent" -> R.string.wa_status_sent
    "delivered" -> R.string.wa_status_delivered
    "read" -> R.string.wa_status_read
    "failed" -> R.string.wa_status_failed
    "not_found" -> R.string.wa_status_not_found
    "accepted" -> R.string.wa_status_accepted
    "already_accepted" -> R.string.wa_status_already_accepted
    "template_required" -> R.string.wa_status_template_required
    "stale_conversation" -> R.string.wa_status_stale_conversation
    "denied", "invalid_draft", "draft_conflict", "stopped" -> R.string.wa_status_not_sent
    else -> R.string.wa_status_unknown
}

/** WhatsApp approval must describe its actual effect, never inherit the save-file default. */
internal fun whatsAppApprovalResources(tool: String, secure: Boolean): Pair<Int, Int>? = when (tool) {
    WhatsAppActions.SEND -> R.string.wa_approve_send_title to R.string.wa_approve_send_body
    WhatsAppActions.ANALYZE -> R.string.wa_approve_analyze_title to R.string.wa_approve_analyze_body
    WhatsAppActions.COMMITMENT -> R.string.wa_approve_project_title to R.string.wa_approve_project_body
    "remember" -> if (secure) R.string.wa_approve_memory_title to R.string.wa_approve_memory_body else null
    else -> null
}
