package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr
import android.app.Activity
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlinx.coroutines.Dispatchers
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.AppLock
import org.ecangi.agent.iaaa.deepmemory.BackupTarget
import org.ecangi.agent.iaaa.deepmemory.Credential
import org.ecangi.agent.iaaa.diag.Stamp

private const val MAX_HEIGHT = 520
private const val FILE_TYPE = "application/octet-stream"
private const val FILE_NAME = "Eagle-memory-recovery.eagle"

/** The owner's protection against losing his memory: what opens a backup, where copies are, and whether each works. */
@Composable
internal fun recoveryScreen(onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    // As in learningScreen: what is shown changes on the main thread only.
    val scope = rememberCoroutineScope { Dispatchers.Main.immediate }
    val state = remember { RecoveryState(context, scope) { id, value -> context.getString(id, value) } }
    LaunchedEffect(Unit) { state.run { "" } }
    AlertDialog(
        modifier = Modifier.testTag("recovery-screen"),
        // A recovery code is shown here: no screenshot, no recording, no preview in the recent apps.
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.recovery_title)) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = MAX_HEIGHT.dp).verticalScroll(rememberScrollState())) {
                if (state.notice.isNotEmpty()) Text(state.notice, color = MaterialTheme.colorScheme.primary)
                state.view?.let { v ->
                    if (v.keyLost) lostSection(state) else {
                        statusSection(v)
                        HorizontalDivider()
                        secretsSection(state, v)
                        HorizontalDivider()
                        placesSection(state, v)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } }
    )
}

@Composable
private fun statusSection(v: RecoveryView) {
    val ready = v.missing.isEmpty()
    Text(stringResource(if (ready) R.string.recovery_active else R.string.recovery_partial),
        Modifier.testTag(if (ready) "recovery-active" else "recovery-partial").announced(),
        color = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
    v.missing.forEach { Text("• " + stringResource(RecoveryText.of(it))) }
    v.problem?.let { Text("⚠️ " + stringResource(RecoveryText.of(it)), color = MaterialTheme.colorScheme.error, modifier = Modifier.announced()) }
}

@Composable
private fun secretField(state: RecoveryState) = OutlinedTextField(state.typed, { state.typed = it },
    Modifier.fillMaxWidth().testTag("recovery-secret"), label = { Text(stringResource(R.string.recovery_type)) },
    visualTransformation = PasswordVisualTransformation(), singleLine = true)

/** A new secret is an authorization, so the phone's own lock is asked first when it has one. */
@Composable
private fun rememberOwnerCheck(): ((() -> Unit) -> Unit) {
    val activity = LocalContext.current as? Activity
    var waiting by remember { mutableStateOf<(() -> Unit)?>(null) }
    val prompt = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) waiting?.invoke()
        waiting = null
    }
    return { action ->
        val lock = activity?.let(AppLock::intent)
        if (lock == null) action() else { waiting = action; prompt.launch(lock) }
    }
}

@Composable
private fun secretsSection(state: RecoveryState, v: RecoveryView) {
    val asOwner = rememberOwnerCheck()
    Text(stringResource(R.string.recovery_secrets), style = MaterialTheme.typography.titleSmall)
    Credential.entries.forEach { c ->
        val checked = v.credentials[c]
        val line = when {
            c in v.waiting -> stringResource(R.string.recovery_waiting)
            c !in v.credentials -> stringResource(R.string.recovery_none)
            checked == null -> stringResource(R.string.recovery_unchecked)
            else -> stringResource(R.string.recovery_checked, Stamp.full(checked))
        }
        Text("${stringResource(RecoveryText.of(c))}: $line")
        if (c.written) TextButton({ asOwner { state.newCode(c) } },
            Modifier.testTag("recovery-new-${c.name}"), !state.busy) {
            val set = c in v.credentials || c in v.waiting
            Text(stringResource(if (set) R.string.recovery_replace else R.string.recovery_create))
        }
    }
    if (state.code.isNotEmpty()) {
        Text(state.code, Modifier.testTag("recovery-code"), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.recovery_write))
    }
    secretField(state)
    TextButton(state::check, Modifier.testTag("recovery-check"), !state.busy && state.typed.isNotEmpty()) {
        Text(stringResource(R.string.recovery_check))
    }
    Text(stringResource(R.string.recovery_forgot), style = MaterialTheme.typography.bodySmall)
    Text(stringResource(R.string.recovery_lock), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun placesSection(state: RecoveryState, v: RecoveryView) {
    Text(stringResource(R.string.recovery_places), style = MaterialTheme.typography.titleSmall)
    BackupTarget.entries.forEach { t ->
        val status = v.targets.getValue(t)
        val (sentence, at) = RecoveryText.state(status)
        val where = if (status.awayFromPhone) R.string.recovery_away else R.string.recovery_on_phone
        Text("${stringResource(RecoveryText.of(t))}: ${stringResource(sentence, Stamp.full(at))}" +
            if (t != BackupTarget.PHONE && status.chosen) " · " + stringResource(where) else "",
            color = MaterialTheme.colorScheme.run { if (status.failingSince > 0) error else onSurface })
        when (t) {
            BackupTarget.PHONE -> Unit
            BackupTarget.CLOUD -> cloudChoice(state)
            BackupTarget.OFFLINE -> offlineChoice(state)
            else -> folderChoice(state, t)
        }
    }
    TextButton(state::saveNow, enabled = !state.busy, modifier = Modifier.why(WhyNot.working(state.busy))) { Text(stringResource(R.string.recovery_now)) }
    TextButton(state::restoreHere, enabled = !state.busy && state.typed.isNotEmpty(), modifier = Modifier.why(WhyNot.first(state.busy to WhyNot.WORKING, state.typed.isEmpty() to tr("اكتب كلمة السر أولاً.")))) {
        Text(stringResource(R.string.recovery_restore_phone))
    }
}

@Composable
private fun folderChoice(state: RecoveryState, t: BackupTarget) {
    val pick = rememberLauncherForActivityResult(OpenDocumentTree()) { uri -> uri?.let { state.choose(t, listOf(it)) } }
    TextButton({ pick.launch(null) }, enabled = !state.busy, modifier = Modifier.why(WhyNot.working(state.busy))) { Text(stringResource(R.string.recovery_choose)) }
}

@Composable
private fun offlineChoice(state: RecoveryState) {
    val save = rememberLauncherForActivityResult(CreateDocument(FILE_TYPE)) { uri ->
        uri?.let { state.choose(BackupTarget.OFFLINE, listOf(it)) }
    }
    TextButton({ save.launch(FILE_NAME) }, enabled = !state.busy, modifier = Modifier.why(WhyNot.working(state.busy))) { Text(stringResource(R.string.recovery_save)) }
}

@Composable
private fun cloudChoice(state: RecoveryState) {
    var first by remember { mutableStateOf<Uri?>(null) }
    val second = rememberLauncherForActivityResult(CreateDocument(FILE_TYPE)) { uri ->
        val one = first
        if (uri != null && one != null) state.choose(BackupTarget.CLOUD, listOf(one, uri))
    }
    val start = rememberLauncherForActivityResult(CreateDocument(FILE_TYPE)) { uri ->
        first = uri
        if (uri != null) second.launch("Eagle-memory-B.eagle")
    }
    TextButton({ start.launch("Eagle-memory-A.eagle") }, enabled = !state.busy, modifier = Modifier.why(WhyNot.working(state.busy))) {
        Text(stringResource(R.string.recovery_choose))
    }
    Text(stringResource(R.string.recovery_cloud_help), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun lostSection(state: RecoveryState) {
    val pick = rememberLauncherForActivityResult(OpenDocument()) { uri -> uri?.let(state::prepare) }
    Text(stringResource(R.string.recovery_lost), color = MaterialTheme.colorScheme.error, modifier = Modifier.announced())
    secretField(state)
    Row {
        val ready = !state.busy && state.typed.isNotEmpty()
        TextButton({ pick.launch(arrayOf("*/*")) }, enabled = ready, modifier = Modifier.why(WhyNot.first(state.busy to WhyNot.WORKING, state.typed.isEmpty() to tr("اكتب كلمة السر أولاً.")))) {
            Text(stringResource(R.string.recovery_lost_file))
        }
        TextButton({ state.prepare(null) }, enabled = ready, modifier = Modifier.why(WhyNot.first(state.busy to WhyNot.WORKING, state.typed.isEmpty() to tr("اكتب كلمة السر أولاً.")))) { Text(stringResource(R.string.recovery_lost_phone)) }
    }
}
