package org.ecangi.agent.cleanv2.components

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.schedule.ScheduledWorker

@Composable
internal fun PhoneTransferControls(firstLaunch: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var restore by remember { mutableStateOf(firstLaunch) }
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    var reload by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(emptyMap<String, String>()) }
    LaunchedEffect(open, refresh) {
        if (open) pending = withContext(Dispatchers.IO) {
            runCatching { ScheduledWorker.store(context).transferSnapshot().filter { it.awaitingActivation }.associate { it.id to it.text } }
                .getOrElse { status = R.string.transfer_failed; emptyMap() }
        }
    }
    fun selected(uri: Uri?, importing: Boolean) {
        if (uri == null) return
        if (password.isEmpty()) { status = R.string.transfer_failed; open = true; return }
        val pass = password.toCharArray()
        password = ""
        repeat = ""
        busy = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    if (importing) MemoryBackup.restore(context, uri, pass)
                    else { MemoryBackup.exportTransfer(context, uri, pass); "" }
                }
                status = when {
                    !importing -> R.string.transfer_exported
                    result == "No memory records to restore." -> R.string.transfer_empty
                    else -> R.string.transfer_restored
                }
                if (importing) { refresh++; reload = true }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                status = R.string.transfer_failed
            } finally {
                pass.fill('\u0000')
                busy = false
            }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { selected(it, false) }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected(it, true) }
    fun close() {
        if (busy) return
        password = ""
        repeat = ""
        open = false
        if (reload) (context as? Activity)?.recreate()
    }
    val label = if (firstLaunch) R.string.restore_eagle_phone else R.string.move_eagle_phone
    TextButton(onClick = { restore = firstLaunch; open = true; status = 0 }) { Text(stringResource(label)) }
    if (!open) return
    AlertDialog(onDismissRequest = ::close, title = { Text(stringResource(label)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (!firstLaunch) TextButton(enabled = !busy, onClick = { restore = !restore; status = 0 }) {
                Text(stringResource(if (restore) R.string.move_eagle_phone else R.string.restore_eagle_phone))
            }
            OutlinedTextField(password, { password = it }, enabled = !busy, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), label = { Text(stringResource(R.string.transfer_pass)) })
            if (!restore) OutlinedTextField(repeat, { repeat = it }, enabled = !busy, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), label = { Text(stringResource(R.string.transfer_repeat)) })
            if (status != 0) Text(stringResource(status))
            if (pending.isNotEmpty()) {
                Text(stringResource(R.string.transfer_held))
                pending.values.forEach { Text(it) }
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    val ids = pending.keys.toSet()
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                ScheduledWorker.store(context).approveTransferred(ids)
                                ScheduledWorker.planAll(context).getOrThrow()
                            }
                            refresh++
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { status = R.string.transfer_failed }
                        finally { busy = false }
                    }
                }) { Text(stringResource(R.string.transfer_activate)) }
            }
        }
    }, confirmButton = {
        TextButton(enabled = !busy && password.length >= 8 && (restore || repeat == password), onClick = {
            if (restore) load.launch(arrayOf("*/*")) else save.launch("Eagle-memory-transfer.eagle")
        }) { Text(stringResource(if (restore) R.string.transfer_open else R.string.transfer_save)) }
    }, dismissButton = { TextButton(enabled = !busy, onClick = ::close) { Text(stringResource(android.R.string.cancel)) } })
}
