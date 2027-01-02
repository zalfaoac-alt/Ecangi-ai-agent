package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalContext
import org.ecangi.agent.R
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.PendingToolApproval
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.cleanv2.voice.spokenAnswer
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.SourceLedger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

/** Approve, Deny, or Deny and stop the whole request (the owner can stop at any moment). */
@Composable
fun ToolApprovalDialog(
    request: PendingToolApproval,
    onDecision: (String, Boolean) -> Unit,
    secure: Boolean = false,
    onStop: () -> Unit
) {
    val arabic = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
    val connector = request.connector
    var account by remember(request.id) { mutableStateOf(connector?.accounts?.singleOrNull()?.first) }
    var allowAlways by remember(request.id) { mutableStateOf(false) }
    val context = LocalContext.current
    val specialLabels = if (request.tool == "overnight_add")
        R.string.overnight_approve_title to R.string.overnight_approve_body
        else whatsAppApprovalResources(request.tool, secure)
    val titleText = specialLabels?.first?.let(context::getString) ?: approvalTitleIn(request.tool, arabic)
    val bodyText = specialLabels?.second?.let(context::getString) ?: approvalBodyIn(request.tool, arabic)
    fun approve() {
        if (connector == null) onDecision(request.id, true) else account?.let { connector.submit(it, allowAlways) }
    }
    fun label(id: Int, usual: String) = if (specialLabels != null) context.getString(id) else usual
    AlertDialog(
        onDismissRequest = { onDecision(request.id, false) },
        properties = androidx.compose.ui.window.DialogProperties(securePolicy = if (secure)
            androidx.compose.ui.window.SecureFlagPolicy.SecureOn else
                androidx.compose.ui.window.SecureFlagPolicy.Inherit),
        modifier = Modifier.testTag("eagle-amber-approval").border(2.dp, EaglePalette.Amber, RoundedCornerShape(27.dp)),
        shape = RoundedCornerShape(27.dp),
        containerColor = EaglePalette.Panel,
        title = { Text(titleText, color = EaglePalette.Amber) },
        text = {
            ShieldThisQuestion()
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(bodyText)
                ActionLogWords.after(request.after)?.let { Text(it, color = EaglePalette.Amber) }
                approvalPreviewText(request, arabic)
                connector?.accounts?.forEach { (id, label) ->
                    accountRow(accountName(label, id), account == id) { account = id }
                }
                if (connector?.strict == true) Text(tr("لا رجعة عن هذا بعد التنفيذ."), color = EaglePalette.Amber)
                if (connector?.allowRemember == true) Row(verticalAlignment =
                    androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = allowAlways, onCheckedChange = { allowAlways = it },
                        modifier = Modifier.named(tr("اسمح دائمًا بهذه الأداة لهذا الحساب")))
                    Text(tr("اسمح دائمًا بهذه الأداة لهذا الحساب"))
                }
                spokenAnswer(request.id, ready = connector == null || account != null, aloud =
                    listOfNotNull(titleText, bodyText,
                    ActionLogWords.after(request.after), ApprovalText.of(request, arabic).whole,
                    tr("لا رجعة عن هذا بعد التنفيذ.").takeIf { connector?.strict == true }).joinToString("\n")) {
                        yes -> if (yes) approve() else onDecision(request.id, false) }
            }
        },
        confirmButton = {
            Button(onClick = ::approve, enabled = connector == null || account != null,
                modifier = Modifier.why(tr("اختر الحساب أولاً.").takeIf { connector != null && account == null }),
                colors = ButtonDefaults.buttonColors(containerColor = EaglePalette.Green,
                    contentColor = EaglePalette.Abyss)) { Text(label(R.string.wa_approve, tr("نفّذ"))) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onDecision(request.id, false); onStop() }) {
                    Text(label(R.string.wa_deny_stop, tr("لا، وأوقف الطلب"))) }
                TextButton(onClick = { onDecision(request.id, false) }) { Text(label(R.string.wa_deny, tr("لا"))) }
            }
        }
    )
}

/** Runtime-only action; never carried by a saved chat message or provider result. */
@Composable
internal fun ComposioConnectCard(
    turn: org.ecangi.agent.iaaa.live.LiveExecutionJournal? = null,
    inChat: Boolean = false
) {
    val context = LocalContext.current
    val link by org.ecangi.agent.iaaa.composio.ComposioModule.connection.collectAsState()
    val pending = link?.takeIf { !inChat || it.belongsTo(turn) } ?: return
    OutlinedCard {
        TextButton(onClick = {
            val url = org.ecangi.agent.iaaa.composio.ComposioModule.takeConnection(pending)
            if (url != null) runCatching {
                context.startActivity(android.content.Intent(
                    android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }) { Text(tr("اربط %s", pending.toolkit)) }
    }
}

/** What the action touches and exactly what it will do: a plain sentence where Eagle knows the tool. */
@Composable
internal fun approvalPreviewText(request: PendingToolApproval, arabic: Boolean) {
    val text = ApprovalText.of(request, arabic)
    if (text.head.isNotBlank())
        Text(text.head, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(vertical = 6.dp))
    if (text.body.isNotBlank()) Text(text.body, style = MaterialTheme.typography.bodySmall)
}

/** Pure: a name the owner understands for an account row; a missing or "null" label never shows. */
internal fun accountName(label: String?, id: String): String {
    val usable = label?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) && it != id }
    return usable?.let { "$it ($id)" }
        ?: tr("حسابك المرتبط") + " ($id)"
}

@Composable
private fun accountRow(name: String, chosen: Boolean, choose: () -> Unit) =
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        RadioButton(selected = chosen, onClick = choose, modifier = Modifier.named(name))
        Text(name)
    }
