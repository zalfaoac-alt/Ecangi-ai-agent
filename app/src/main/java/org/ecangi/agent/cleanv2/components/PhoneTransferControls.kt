package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhoneAndroid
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
import org.ecangi.agent.iaaa.deepmemory.PhoneTransferFile
import org.ecangi.agent.iaaa.deepmemory.PhoneTransferFile.Failure
import org.ecangi.agent.iaaa.schedule.ScheduledWorker

internal fun transferActionEnabled(restore: Boolean, busy: Boolean, password: String, repeat: String): Boolean =
    !busy && password.length >= 8 && (restore || repeat == password)

internal fun transferSuccessStatus(restoring: Boolean, result: String): Int = when {
    !restoring -> R.string.transfer_exported
    result == MemoryBackup.EMPTY_RESTORE_RESULT -> R.string.transfer_empty
    else -> R.string.transfer_restored
}

internal fun transferShowsChecklist(status: Int): Boolean =
    status == R.string.transfer_exported || status == R.string.transfer_restored

internal fun transferStatus(problem: Failure, lowerBound: Boolean = false): Int = when (problem) {
    Failure.PASSPHRASE_OR_AUTHENTICATION -> R.string.transfer_passphrase_failed
    Failure.INVALID_FILE -> R.string.transfer_file_invalid
    Failure.TOO_LARGE -> if (lowerBound) R.string.transfer_size_read_limit else R.string.transfer_size_exceeded
    Failure.RESTORE_PENDING -> R.string.transfer_restore_pending
    Failure.MEMORY_UNREADABLE -> R.string.transfer_memory_unreadable
    Failure.FILE_UNREADABLE -> R.string.transfer_file_unreadable
    Failure.STORAGE_WRITE_FAILED -> R.string.transfer_storage_failed
}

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
    var reportedBytes by remember { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    var reload by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(emptyMap<String, String>()) }
    LaunchedEffect(open, refresh) {
        if (open) try {
            pending = withContext(Dispatchers.IO) {
                ScheduledWorker.store(context).transferSnapshot().filter { it.awaitingActivation }.associate { it.id to it.text }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            pending = emptyMap()
            // Do not hide the result of the completed transfer if reminders alone cannot be loaded.
            if (status == 0) status = R.string.transfer_memory_unreadable
        }
    }
    fun selected(uri: Uri?, importing: Boolean) {
        if (uri == null) return
        if (password.isEmpty()) { status = R.string.transfer_passphrase_required; open = true; return }
        val pass = password.toCharArray()
        password = ""
        repeat = ""
        busy = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    if (importing) MemoryBackup.restore(context, uri, pass, transfer = true)
                    else { MemoryBackup.exportTransfer(context, uri, pass); "" }
                }
                status = transferSuccessStatus(importing, result)
                if (status == R.string.transfer_restored) { refresh++; reload = true }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PhoneTransferFile.Problem) {
                reportedBytes = e.bytes
                status = transferStatus(e.kind, e.lowerBound)
            } catch (_: Exception) {
                status = R.string.transfer_storage_failed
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
    settingRow(stringResource(label), Icons.Default.PhoneAndroid, "drawer-phone-transfer") { restore = firstLaunch; open = true; status = 0 }
    if (!open) return
    AlertDialog(onDismissRequest = ::close, title = { Text(stringResource(label)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (!firstLaunch) TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { restore = !restore; status = 0 }) {
                Text(stringResource(if (restore) R.string.move_eagle_phone else R.string.restore_eagle_phone))
            }
            OutlinedTextField(password, { password = it }, enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), singleLine = true,
                visualTransformation = PasswordVisualTransformation(), label = {
                    Text(stringResource(if (restore) R.string.recovery_type else R.string.transfer_pass)) })
            if (!restore) OutlinedTextField(repeat, { repeat = it }, enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), singleLine = true,
                visualTransformation = PasswordVisualTransformation(), label = { Text(stringResource(R.string.transfer_repeat)) })
            if (status == R.string.transfer_size_exceeded || status == R.string.transfer_size_read_limit) {
                Text(stringResource(status, reportedBytes))
            } else if (status != 0) Text(stringResource(status))
            if (transferShowsChecklist(status)) {
                Text(stringResource(R.string.transfer_excluded_title))
                Text(stringResource(R.string.transfer_excluded_keys))
                Text(stringResource(R.string.transfer_excluded_firebase))
                Text(stringResource(R.string.transfer_excluded_device))
            }
            if (pending.isNotEmpty()) {
                Text(stringResource(R.string.transfer_held))
                pending.values.forEach { Text(it) }
                TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = {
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
                        catch (_: Exception) { status = R.string.transfer_reminders_failed }
                        finally { busy = false }
                    }
                }) { Text(stringResource(R.string.transfer_activate)) }
            }
        }
    }, confirmButton = {
        TextButton(enabled = transferActionEnabled(restore, busy, password, repeat), modifier = Modifier.why(WhyNot.first(busy to WhyNot.WORKING, (password.length < 8) to tr("كلمة السر 8 أحرف على الأقل."), (!restore && repeat != password) to tr("كلمتا السر غير متطابقتين."))), onClick = {
            if (restore) load.launch(arrayOf("*/*")) else save.launch("Eagle-memory-transfer.eagle")
        }) { Text(stringResource(if (restore) R.string.transfer_open else R.string.transfer_save)) }
    }, dismissButton = { TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = ::close) { Text(stringResource(android.R.string.cancel)) } })
}
