package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr
import androidx.compose.ui.Modifier
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.BackupSight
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

private const val HTTP_UNAUTHORIZED = 401
private const val MAX_VISIBLE_MODELS = 30
private const val MIN_CONTEXT_TOKENS = 1024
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

private fun catalogFailure(error: Exception): Int = when (error) {
    is CompatibleRefusal -> R.string.independence_refused
    is CompatibleHttpError -> if (error.code == HTTP_UNAUTHORIZED) R.string.independence_bad_key
        else R.string.independence_catalog_failed
    else -> R.string.independence_catalog_failed
}

@Composable
private fun providerPresets(enabled: Boolean, choose: (ProviderPreset) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(enabled = enabled, modifier = Modifier.why(WhyNot.working(!enabled)), onClick = { open = true }) { Text(stringResource(R.string.independence_presets)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ProviderPreset.entries.forEach { preset ->
                DropdownMenuItem(text = { Text(if (preset == ProviderPreset.PRIVATE) stringResource(R.string
                    .independence_private) else preset.label) },
                    onClick = { open = false; choose(preset) })
            }
        }
    }
}
@Composable
private fun providerModelChoices(models: List<DiscoveredModel>, search: String, enabled: Boolean, choose: (
    DiscoveredModel) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val visible = models.filter { search.isBlank() || it.id.contains(search, ignoreCase = true) }.take(
        MAX_VISIBLE_MODELS)
    Box {
        TextButton(enabled = enabled && visible.isNotEmpty(), modifier = Modifier.why(WhyNot.first(!enabled to WhyNot.WORKING, visible.isEmpty() to tr("لا نماذج تطابق البحث."))), onClick = { open = true }) {
            Text(stringResource(R.string.independence_choose, visible.size, models.size))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            visible.forEach { item -> DropdownMenuItem(text = {
                Column {
                    Text(item.id)
                    Text(stringResource(R.string.independence_model_metadata, item.context?.toString() ?: "?", item
                        .tools?.toString() ?: "?",
                        item.inputUsdPerMillion?.toString() ?: "?", item.outputUsdPerMillion?.toString() ?: "?"))
                }
            }, onClick = { open = false; choose(item) }) }
        }
    }
}
/** Signs in once before saving, so a wrong password is never kept. Null means it was saved. */
internal class BackupProviderDraft(initial: BackupModel?, initialStatus: Int?) {
    var saved by mutableStateOf(initial)
    var name by mutableStateOf(saved?.name.orEmpty())
    var url by mutableStateOf(saved?.baseUrl.orEmpty())
    var model by mutableStateOf(saved?.model.orEmpty())
    var input by mutableStateOf(saved?.prices?.input?.toString().orEmpty())
    var output by mutableStateOf(saved?.prices?.output?.toString().orEmpty())
    var key by mutableStateOf(""); var draftAddress by mutableStateOf("")
    var stream by mutableStateOf(saved?.stream == true)
    var contextLimit by mutableStateOf(saved?.contextLimit?.toString().orEmpty())
    var discovered by mutableStateOf<List<DiscoveredModel>>(emptyList())
    var catalogStatus by mutableStateOf<Int?>(null)
    var busy by mutableStateOf(false)
    var status by mutableStateOf(initialStatus)
}

internal class BackupActions(val store: BackupModel.Store, private val draft: BackupProviderDraft,
                            private val context: Context, private val scope: kotlinx.coroutines.CoroutineScope) {
    fun change(edit: (BackupModel) -> BackupModel) = with(draft) {
        store.update(edit)
        saved = store.read()
    }
        fun discover(): Unit = with(draft) {
            val address = url; val credential = BackupModel.draftKey(key, draftAddress, address).ifBlank { store.keyFor(
                address) }
            busy = true; discovered = emptyList(); catalogStatus = R.string.independence_testing
            scope.launch {
                try {
                    runCatching {
                        val result = ProviderCatalog().discover(address, credential)
                    if (url == address && BackupModel.draftKey(key, draftAddress, address).ifBlank { store.keyFor(
                        address) } == credential) {
                        discovered = result; catalogStatus = R.string.independence_catalog_ready
                    }
                    }.onFailure { failure ->
                        when (failure) {
                            is CancellationException -> throw failure
                            is Exception -> catalogStatus = catalogFailure(failure)
                            else -> throw failure
                        }
                    }
                } finally { busy = false }
            }
        }

        fun save(): Unit = with(draft) {
            val old = saved
            val limit = contextLimit.trim().toIntOrNull()?.takeIf { it >= MIN_CONTEXT_TOKENS }
            val typed = BackupModel.of(name, url, model, input, output)
                ?.takeIf { contextLimit.isBlank() || limit != null }?.copy(stream = stream, contextLimit = limit)
                ?.let {
                    if (old == null || old.baseUrl != it.baseUrl || old.model != it.model) it
                    else it.copy(shareAll = old.shareAll, first = old.first, passed = old.passed, sees = old.sees)
                }
            if (typed == null || !runCatching { store.save(typed, BackupModel.draftKey(key, draftAddress, typed
                .baseUrl)) }.getOrDefault(false)) {
                status = R.string.independence_invalid
            } else {
                key = ""; draftAddress = ""
                busy = true
                status = R.string.independence_testing
                scope.launch {
                    try { status = examText(examine(context, store)) } finally { busy = false; saved = store.read() }
                }
            }
        }
}

@Composable
internal fun backupSection() {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { BackupModel.Store(context) }
    val scope = rememberCoroutineScope()
    val draft = remember {
        val saved = store.read()
        BackupProviderDraft(saved, saved?.let {
            if (it.accepted(store.key())) R.string.independence_passed else R.string.independence_not_tested
        })
    }
    val actions = BackupActions(store, draft, context, scope)
    backupHeader(draft, actions)
    backupForm(draft)
    backupCatalog(draft, actions)
    backupSaved(draft, actions)
}

@Composable
private fun backupHeader(draft: BackupProviderDraft, actions: BackupActions): Unit = with(draft) {
    Text(stringResource(R.string.independence_backup), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.independence_backup_help), style = MaterialTheme.typography.bodySmall)
    val active = saved?.takeIf { it.main && it.accepted(actions.store.key()) }
    Text(stringResource(R.string.independence_active, active?.name ?: "DeepSeek", active?.model ?: stringResource(R
        .string.independence_primary_dynamic)))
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
}
@Composable
private fun backupForm(draft: BackupProviderDraft): Unit = with(draft) {
    settingField(name, R.string.independence_name) { name = it }
    settingField(url, R.string.independence_url) { key = BackupModel.draftKey(key, draftAddress, it); url = it;
        discovered = emptyList(); catalogStatus = null }
    settingField(model, R.string.independence_model) { model = it }
    settingChoice(stream, WhyNot.working(busy), R.string.independence_stream) { stream = it }
    settingField(contextLimit, R.string.independence_context) { contextLimit = it }
    Text(stringResource(R.string.independence_context_help), style = MaterialTheme.typography.bodySmall)
    settingField(input, R.string.independence_input) { input = it }
    settingField(output, R.string.independence_output) { output = it }
    settingField(key, R.string.independence_key, secret = true) { key = it; draftAddress = url; discovered = emptyList(
        ); catalogStatus = null }
}
@Composable
private fun backupCatalog(draft: BackupProviderDraft, actions: BackupActions): Unit = with(draft) {
    TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { actions.discover() }) { Text(stringResource(R.string
        .independence_discover)) }
    catalogStatus?.let { Text(stringResource(it)) }
    if (discovered.isNotEmpty()) providerModelChoices(discovered, model, !busy) { picked ->
        model = picked.id; contextLimit = picked.context?.takeIf { it >= MIN_CONTEXT_TOKENS }?.toString().orEmpty()
        input = ""; output = ""
    }
    TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { actions.save() }) { Text(stringResource(R.string.independence_save_test)) }
}
@Composable
private fun backupSaved(draft: BackupProviderDraft, actions: BackupActions): Unit = with(draft) {
    status?.let { Text(stringResource(it)) }
    if (saved?.sees == true) Text(stringResource(R.string.independence_sees))
    saved?.let { Text(stringResource(R.string.independence_saved_model, it.name, it.model, it.baseUrl)) }
    saved?.let { current ->
        val passed = current.accepted(actions.store.key())
        settingChoice(current.shareAll, WhyNot.first(busy to WhyNot.WORKING, !passed to tr("احفظ النموذج واختبره أولاً.")), R.string.independence_share) {
            on ->
            actions.change { it.copy(shareAll = on, first = it.first && on) }
        }
        settingChoice(current.first, WhyNot.first(busy to WhyNot.WORKING, !passed to tr("احفظ النموذج واختبره أولاً."),
            !current.shareAll to tr("وافق أولاً على مشاركة المحادثة معه.")), R.string
            .independence_first) { on ->
            actions.change { it.copy(first = on) }
        }
        TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = {
            actions.store.remove(); saved = null; status = null; name = ""; url = ""; model = ""; input = ""; output =
                ""; key = ""; draftAddress = ""; stream = false; contextLimit = ""; discovered = emptyList();
                catalogStatus = null
        }) { Text(stringResource(R.string.independence_remove)) }
    }
}
