package org.ecangi.agent.cleanv2.components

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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.AppLock
import org.ecangi.agent.iaaa.deepmemory.BackupTarget
import org.ecangi.agent.iaaa.deepmemory.Credential
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.diag.Stamp

private const val MAX_HEIGHT = 520
private const val FILE_TYPE = "application/octet-stream"
private const val FILE_NAME = "Eagle-memory-recovery.eagle"

/** What the screen holds between taps. The new code and the typed secret live only here and only while it is open. */
private class RecoveryState(private val context: android.content.Context, private val scope: CoroutineScope) {
    var view by mutableStateOf<RecoveryView?>(null)
    var notice by mutableStateOf("")
    var busy by mutableStateOf(false)
    var code by mutableStateOf("")
    var typed by mutableStateOf("")

    fun text(id: Int, vararg args: Any) = context.getString(id, *args)
    fun secret() = typed.toCharArray().also { typed = "" }

    /** Runs one action off the main thread; [block] returns the sentence to show ("" = none). */
    fun run(onError: Int = R.string.recovery_failed, block: suspend () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            notice = try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                text(onError)
            }
            view = withContext(Dispatchers.IO) { RecoveryActions.view(context) }
            busy = false
        }
    }

    fun newCode(c: Credential) = run { code = RecoveryActions.newCode(context, c); "" }
    fun check() = secret().let { s ->
        run(R.string.recovery_check_bad) {
            val opened = MemoryBackup.checkCredential(context, s)
            code = ""
            text(R.string.recovery_check_ok, text(RecoveryText.of(opened)))
        }
    }

    /** The offline file is written once; the other places go on being updated. */
    fun choose(t: BackupTarget, uris: List<Uri>) = run {
        done(if (t == BackupTarget.OFFLINE) MemoryBackup.saveOffline(context, uris.first())
            else RecoveryActions.choose(context, t, uris))
    }

    fun saveNow() = run { done(MemoryBackup.autoBackup(context, everywhere = true)) }
    fun prepare(uri: Uri?) = secret().let { s ->
        run { RecoveryActions.prepareAfterLoss(context, uri, s); text(R.string.recovery_lost_done) }
    }

    fun restoreHere() = secret().let { s -> run { RecoveryActions.restoreFromPhone(context, s); text(R.string.recovery_done) } }
    private fun done(ok: Boolean) = text(if (ok) R.string.recovery_done else R.string.recovery_failed)
}

/** The owner's protection against losing his memory: what opens a backup, where copies are, and whether each works. */
@Composable
internal fun recoveryScreen(onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val state = remember { RecoveryState(context, scope) }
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
        Modifier.testTag(if (ready) "recovery-active" else "recovery-partial"),
        color = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
    v.missing.forEach { Text("• " + stringResource(RecoveryText.of(it))) }
    v.problem?.let { Text("⚠️ " + stringResource(RecoveryText.of(it)), color = MaterialTheme.colorScheme.error) }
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
            c !in v.credentials -> stringResource(R.string.recovery_none)
            checked == null -> stringResource(R.string.recovery_unchecked)
            else -> stringResource(R.string.recovery_checked, Stamp.full(checked))
        }
        Text("${stringResource(RecoveryText.of(c))}: $line")
        if (c.written) TextButton({ asOwner { state.newCode(c) } }, Modifier.testTag("recovery-new-${c.name}"), !state.busy) {
            Text(stringResource(if (c in v.credentials) R.string.recovery_replace else R.string.recovery_create))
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
            color = if (status.failingSince > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        when (t) {
            BackupTarget.PHONE -> Unit
            BackupTarget.CLOUD -> cloudChoice(state)
            BackupTarget.OFFLINE -> offlineChoice(state)
            else -> folderChoice(state, t)
        }
    }
    TextButton(state::saveNow, enabled = !state.busy) { Text(stringResource(R.string.recovery_now)) }
    TextButton(state::restoreHere, enabled = !state.busy && state.typed.isNotEmpty()) {
        Text(stringResource(R.string.recovery_restore_phone))
    }
}

@Composable
private fun folderChoice(state: RecoveryState, t: BackupTarget) {
    val pick = rememberLauncherForActivityResult(OpenDocumentTree()) { uri -> uri?.let { state.choose(t, listOf(it)) } }
    TextButton({ pick.launch(null) }, enabled = !state.busy) { Text(stringResource(R.string.recovery_choose)) }
}

@Composable
private fun offlineChoice(state: RecoveryState) {
    val save = rememberLauncherForActivityResult(CreateDocument(FILE_TYPE)) { uri ->
        uri?.let { state.choose(BackupTarget.OFFLINE, listOf(it)) }
    }
    TextButton({ save.launch(FILE_NAME) }, enabled = !state.busy) { Text(stringResource(R.string.recovery_save)) }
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
    TextButton({ start.launch("Eagle-memory-A.eagle") }, enabled = !state.busy) {
        Text(stringResource(R.string.recovery_choose))
    }
    Text(stringResource(R.string.recovery_cloud_help), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun lostSection(state: RecoveryState) {
    val pick = rememberLauncherForActivityResult(OpenDocument()) { uri -> uri?.let(state::prepare) }
    Text(stringResource(R.string.recovery_lost), color = MaterialTheme.colorScheme.error)
    secretField(state)
    Row {
        val ready = !state.busy && state.typed.isNotEmpty()
        TextButton({ pick.launch(arrayOf("*/*")) }, enabled = ready) { Text(stringResource(R.string.recovery_lost_file)) }
        TextButton({ state.prepare(null) }, enabled = ready) { Text(stringResource(R.string.recovery_lost_phone)) }
    }
}
