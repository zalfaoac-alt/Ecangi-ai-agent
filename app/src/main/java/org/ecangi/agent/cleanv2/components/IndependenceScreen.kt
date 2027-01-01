package org.ecangi.agent.cleanv2.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Hub
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.composio.ComposioError
import org.ecangi.agent.iaaa.composio.ComposioFailure
import org.ecangi.agent.iaaa.composio.DirectGmailAccount
import org.ecangi.agent.iaaa.composio.GmailImapMailbox
import org.ecangi.agent.iaaa.provider.ModelExam
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope

private const val APP_PASSWORDS = "https://myaccount.google.com/apppasswords"
/** Pure: what the owner reads after the test. */
@StringRes
internal fun examText(result: ModelExam.Result): Int = when (result) {
    ModelExam.Result.PASSED -> R.string.independence_passed
    ModelExam.Result.UNREACHABLE -> R.string.independence_unreachable
    ModelExam.Result.BAD_KEY -> R.string.independence_bad_key
    ModelExam.Result.BUDGET -> R.string.independence_budget
    ModelExam.Result.REFUSED -> R.string.independence_refused
    ModelExam.Result.NO_TOOLS -> R.string.independence_no_tools
    ModelExam.Result.WRONG_ANSWER -> R.string.independence_wrong_answer
    ModelExam.Result.NO_ROUTE -> R.string.independence_no_route
    ModelExam.Result.LIMIT -> R.string.independence_limit
}

/** The four subjects of this window, one at a time: together they made him fill the wrong box (26 Dec 2026). */
internal enum class IndependenceSection(@StringRes val title: Int, val tag: String) {
    FREE(R.string.free_first_title, "independence-free"),
    OTHERS(R.string.dynamic_provider_title, "independence-others"),
    BACKUP(R.string.independence_backup, "independence-backup"),
    MAIL(R.string.independence_mail, "independence-mail")
}

/** One button in settings, so the settings list stays short. */
@Composable
internal fun independenceEntry() {
    var open by remember { mutableStateOf(false) }
    settingRow(stringResource(R.string.independence_title), Icons.Default.Hub, "settings-independence") { open = true }
    var shown by remember { mutableStateOf<IndependenceSection?>(null) }
    if (open) AlertDialog(
        onDismissRequest = { if (shown == null) open = false else shown = null },
        title = { Text(stringResource(shown?.title ?: R.string.independence_title)) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                when (shown) {
                    null -> IndependenceSection.entries.forEach { section ->
                        TextButton(onClick = { shown = section }, Modifier.fillMaxWidth().testTag(section.tag)) {
                            Text(stringResource(section.title), Modifier.fillMaxWidth())
                        }
                    }
                    IndependenceSection.FREE -> freeFirstSection()
                    IndependenceSection.OTHERS -> dynamicProviderSection()
                    IndependenceSection.BACKUP -> backupSection()
                    IndependenceSection.MAIL -> mailSection()
                }
            }
        },
        dismissButton = { if (shown != null) TextButton(onClick = { shown = null }) { Text(tr("رجوع")) } },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.action_close)) } })
}

@Composable
internal fun settingField(value: String, @StringRes label: Int, secret: Boolean = false, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, label = { Text(stringResource(label)) }, singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)

@Composable
internal fun settingChoice(on: Boolean, whyNot: String?, @StringRes label: Int, onChange: (Boolean) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = on, onCheckedChange = onChange, enabled = whyNot == null,
            modifier = Modifier.named(stringResource(label)).why(whyNot))
    }

private suspend fun connectMail(store: DirectGmailAccount.Store, account: DirectGmailAccount): Int? =
    offMain {
        try {
            GmailImapMailbox(account).check()
            store.save(account)
            null
        } catch (e: ComposioFailure) {
            if (e.code == ComposioError.AUTH) R.string.independence_mail_refused else R.string.independence_mail_failed
        } catch (_: IllegalStateException) {
            R.string.independence_mail_failed
        }
    }
@Composable
private fun mailSection() {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { DirectGmailAccount.Store(context) }
    val scope = rememberMainScope()
    var saved by remember { mutableStateOf(store.read()?.address) }
    var address by remember { mutableStateOf(saved.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Int?>(null) }
    Text(stringResource(R.string.independence_mail), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.independence_mail_help), style = MaterialTheme.typography.bodySmall)
    saved?.let { Text(stringResource(R.string.independence_mail_ready, it)) }
    TextButton(onClick = {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(APP_PASSWORDS))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }) { Text(stringResource(R.string.independence_mail_get)) }
    settingField(address, R.string.independence_mail_address) { address = it }
    settingField(password, R.string.independence_mail_password, secret = true) { password = it }
    TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = {
        val account = DirectGmailAccount.of(address, password)
        if (account == null) status = R.string.independence_mail_invalid else {
            password = ""
            busy = true
            status = R.string.independence_testing
            scope.launch {
                try { status = connectMail(store, account) } finally { busy = false; saved = store.read()?.address }
            }
        }
    }) { Text(stringResource(R.string.independence_save_test)) }
    status?.let { Text(stringResource(it)) }
    if (saved != null) TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = {
        val selected = saved?.let { DirectGmailAccount.idForLabel(it) }
        val removed = selected != null && store.removeIf(selected)
        saved = store.read()?.address
        address = saved.orEmpty()
        if (!removed) status = R.string.independence_mail_failed
    }) {
        Text(stringResource(R.string.independence_remove))
    }
}
