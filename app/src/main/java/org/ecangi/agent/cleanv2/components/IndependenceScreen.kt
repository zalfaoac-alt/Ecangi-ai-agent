package org.ecangi.agent.cleanv2.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.BackupSight
import org.ecangi.agent.iaaa.composio.ComposioError
import org.ecangi.agent.iaaa.composio.ComposioFailure
import org.ecangi.agent.iaaa.composio.DirectGmailAccount
import org.ecangi.agent.iaaa.composio.GmailImapMailbox
import org.ecangi.agent.iaaa.provider.BackupModel
import org.ecangi.agent.iaaa.provider.BackupMind
import org.ecangi.agent.iaaa.provider.ModelExam
import org.ecangi.agent.iaaa.provider.OpenAiCompatibleProvider
import org.ecangi.agent.iaaa.provider.ProviderCatalog
import org.ecangi.agent.iaaa.provider.ProviderPreset
import org.ecangi.agent.iaaa.provider.DiscoveredModel
import org.ecangi.agent.iaaa.provider.CompatibleHttpError
import org.ecangi.agent.iaaa.provider.CompatibleRefusal
import kotlinx.coroutines.CancellationException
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
}

/** One button in settings, so the settings list stays short. */
@Composable
internal fun independenceEntry() {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("🧠 " + stringResource(R.string.independence_title)) }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.independence_title)) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                backupSection()
                Spacer(Modifier.height(20.dp))
                mailSection()
                Spacer(Modifier.height(20.dp))
                freeFirstSection(); dynamicProviderSection()
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.action_close)) } })
}

@Composable
private fun settingField(value: String, @StringRes label: Int, secret: Boolean = false, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, label = { Text(stringResource(label)) }, singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)

@Composable
private fun settingChoice(on: Boolean, enabled: Boolean, @StringRes label: Int, onChange: (Boolean) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = on, onCheckedChange = onChange, enabled = enabled)
    }

private suspend fun examine(context: Context, store: BackupModel.Store) = withContext(Dispatchers.IO) {
    val model = checkNotNull(store.read())
    val key = store.key()
    val provider = OpenAiCompatibleProvider(model, key, BackupMind.meter(context, model.name))
    val receipt = "R" + java.util.UUID.randomUUID().toString().substringBefore('-')
    ModelExam.run(provider, receipt).also { result ->
        val sees = result == ModelExam.Result.PASSED && BackupSight.exam(provider)
        store.update { if (it.fingerprint(key) == model.fingerprint(key)) it.examined(result, key, sees) else it }
    }
}

@Composable
private fun backupSection() {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { BackupModel.Store(context) }
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf(store.read()) }
    var name by remember { mutableStateOf(saved?.name.orEmpty()) }
    var url by remember { mutableStateOf(saved?.baseUrl.orEmpty()) }
    var model by remember { mutableStateOf(saved?.model.orEmpty()) }
    var input by remember { mutableStateOf(saved?.prices?.input?.toString().orEmpty()) }
    var output by remember { mutableStateOf(saved?.prices?.output?.toString().orEmpty()) }
    var key by remember { mutableStateOf("") }; var draftAddress by remember { mutableStateOf("") }
    var stream by remember { mutableStateOf(saved?.stream == true) }
    var contextLimit by remember { mutableStateOf(saved?.contextLimit?.toString().orEmpty()) }
    var discovered by remember { mutableStateOf<List<DiscoveredModel>>(emptyList()) }
    var catalogStatus by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember {
        mutableStateOf(saved?.let {
            if (it.accepted(store.key())) R.string.independence_passed else R.string.independence_not_tested
        })
    }
    fun change(edit: (BackupModel) -> BackupModel) { store.update(edit); saved = store.read() }
    Text(stringResource(R.string.independence_backup), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.independence_backup_help), style = MaterialTheme.typography.bodySmall)
    val active = saved?.takeIf { it.main && it.accepted(store.key()) }
    Text(stringResource(R.string.independence_active, active?.name ?: "DeepSeek", active?.model ?: stringResource(R.string.independence_primary_dynamic)))
    Text(stringResource(R.string.independence_remote_notice), style = MaterialTheme.typography.bodySmall)
    val preset = ProviderPreset.entries.firstOrNull { it.url.isNotEmpty() && BackupModel.sameOrigin(it.url, url) }
    Text(stringResource(when (preset) {
        ProviderPreset.OPEN_ROUTER, ProviderPreset.HUGGING_FACE -> R.string.independence_router_notice
        ProviderPreset.TOGETHER, ProviderPreset.FIREWORKS -> R.string.independence_managed_notice
        else -> R.string.independence_host_notice
    }), style = MaterialTheme.typography.bodySmall)
    providerPresets(!busy) { preset ->
        name = preset.label; url = preset.url; key = ""; draftAddress = ""; model = ""; discovered = emptyList()
        input = ""; output = ""; contextLimit = ""; catalogStatus = null
    }
    settingField(name, R.string.independence_name) { name = it }
    settingField(url, R.string.independence_url) { key = BackupModel.draftKey(key, draftAddress, it); url = it; discovered = emptyList(); catalogStatus = null }
    settingField(model, R.string.independence_model) { model = it }
    settingChoice(stream, !busy, R.string.independence_stream) { stream = it }
    settingField(contextLimit, R.string.independence_context) { contextLimit = it }
    Text(stringResource(R.string.independence_context_help), style = MaterialTheme.typography.bodySmall)
    settingField(input, R.string.independence_input) { input = it }
    settingField(output, R.string.independence_output) { output = it }
    settingField(key, R.string.independence_key, secret = true) { key = it; draftAddress = url; discovered = emptyList(); catalogStatus = null }
    TextButton(enabled = !busy, onClick = {
        val address = url; val credential = BackupModel.draftKey(key, draftAddress, address).ifBlank { store.keyFor(address) }
        busy = true; discovered = emptyList(); catalogStatus = R.string.independence_testing
        scope.launch {
            try {
                val result = ProviderCatalog().discover(address, credential)
                if (url == address && BackupModel.draftKey(key, draftAddress, address).ifBlank { store.keyFor(address) } == credential) {
                    discovered = result; catalogStatus = R.string.independence_catalog_ready
                }
            } catch (e: CancellationException) { throw e }
            catch (e: CompatibleRefusal) { catalogStatus = R.string.independence_refused }
            catch (e: CompatibleHttpError) {
                catalogStatus = if (e.code == 401) R.string.independence_bad_key else R.string.independence_catalog_failed
            } catch (_: Exception) { catalogStatus = R.string.independence_catalog_failed }
            finally { busy = false }
        }
    }) { Text(stringResource(R.string.independence_discover)) }
    catalogStatus?.let { Text(stringResource(it)) }
    if (discovered.isNotEmpty()) providerModelChoices(discovered, model, !busy) { picked ->
        model = picked.id; contextLimit = picked.context?.takeIf { it >= 1024 }?.toString().orEmpty()
        input = ""; output = ""
    }
    TextButton(enabled = !busy, onClick = {
        val old = saved
        val limit = contextLimit.trim().toIntOrNull()?.takeIf { it >= 1024 }
        val typed = BackupModel.of(name, url, model, input, output)
            ?.takeIf { contextLimit.isBlank() || limit != null }?.copy(stream = stream, contextLimit = limit)
            ?.let {
                if (old == null || old.baseUrl != it.baseUrl || old.model != it.model) it
                else it.copy(shareAll = old.shareAll, first = old.first, passed = old.passed, sees = old.sees)
            }
        if (typed == null || !runCatching { store.save(typed, BackupModel.draftKey(key, draftAddress, typed.baseUrl)) }.getOrDefault(false)) {
            status = R.string.independence_invalid
        } else {
            key = ""; draftAddress = ""
            busy = true
            status = R.string.independence_testing
            scope.launch {
                try { status = examText(examine(context, store)) } finally { busy = false; saved = store.read() }
            }
        }
    }) { Text(stringResource(R.string.independence_save_test)) }
    status?.let { Text(stringResource(it)) }
    if (saved?.sees == true) Text(stringResource(R.string.independence_sees))
    saved?.let { Text(stringResource(R.string.independence_saved_model, it.name, it.model, it.baseUrl)) }
    saved?.let { current ->
        settingChoice(current.shareAll, !busy && current.accepted(store.key()), R.string.independence_share) { on ->
            change { it.copy(shareAll = on, first = it.first && on) }
        }
        settingChoice(current.first, !busy && current.shareAll && current.accepted(store.key()), R.string.independence_first) { on ->
            change { it.copy(first = on) }
        }
        TextButton(enabled = !busy, onClick = {
            store.remove(); saved = null; status = null; name = ""; url = ""; model = ""; input = ""; output = ""; key = ""; draftAddress = ""; stream = false; contextLimit = ""; discovered = emptyList(); catalogStatus = null
        }) { Text(stringResource(R.string.independence_remove)) }
    }
}

@Composable
private fun providerPresets(enabled: Boolean, choose: (ProviderPreset) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(enabled = enabled, onClick = { open = true }) { Text(stringResource(R.string.independence_presets)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ProviderPreset.entries.forEach { preset ->
                DropdownMenuItem(text = { Text(if (preset == ProviderPreset.PRIVATE) stringResource(R.string.independence_private) else preset.label) },
                    onClick = { open = false; choose(preset) })
            }
        }
    }
}

@Composable
private fun providerModelChoices(models: List<DiscoveredModel>, search: String, enabled: Boolean, choose: (DiscoveredModel) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val visible = models.filter { search.isBlank() || it.id.contains(search, ignoreCase = true) }.take(30)
    Box {
        TextButton(enabled = enabled && visible.isNotEmpty(), onClick = { open = true }) {
            Text(stringResource(R.string.independence_choose, visible.size, models.size))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            visible.forEach { item -> DropdownMenuItem(text = {
                Column {
                    Text(item.id)
                    Text(stringResource(R.string.independence_model_metadata, item.context?.toString() ?: "?", item.tools?.toString() ?: "?",
                        item.inputUsdPerMillion?.toString() ?: "?", item.outputUsdPerMillion?.toString() ?: "?"))
                }
            }, onClick = { open = false; choose(item) }) }
        }
    }
}

/** Signs in once before saving, so a wrong password is never kept. Null means it was saved. */
private suspend fun connectMail(store: DirectGmailAccount.Store, account: DirectGmailAccount): Int? =
    withContext(Dispatchers.IO) {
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
    val scope = rememberCoroutineScope()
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
    TextButton(enabled = !busy, onClick = {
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
    if (saved != null) TextButton(enabled = !busy, onClick = { store.remove(); saved = null; address = "" }) {
        Text(stringResource(R.string.independence_remove))
    }
}
