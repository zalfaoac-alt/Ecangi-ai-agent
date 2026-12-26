package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.provider.get

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.provider.BackupModel
import org.ecangi.agent.iaaa.provider.DiscoveredModel
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.ecangi.agent.iaaa.provider.DynamicProviderRuntime
import org.ecangi.agent.iaaa.provider.ModelExam
import org.ecangi.agent.iaaa.provider.ProviderCatalog
import org.ecangi.agent.iaaa.provider.CompatibleHttpError
import org.ecangi.agent.iaaa.screen.ScreenPolicy

private const val HTTP_UNAUTHORIZED = 401
private const val MIN_CONTEXT_TOKENS = 1024

internal class DynamicEditorDraft(saved: DynamicProviderRegistry.Profile?) {
    var name by mutableStateOf(saved?.model?.name.orEmpty())
    var url by mutableStateOf(saved?.model?.baseUrl.orEmpty())
    var model by mutableStateOf(saved?.model?.model.orEmpty())
    var input by mutableStateOf(saved?.model?.prices?.input?.toString() ?: "0")
    var output by mutableStateOf(saved?.model?.prices?.output?.toString() ?: "0")
    var limit by mutableStateOf(saved?.model?.contextLimit?.toString().orEmpty())
    var stream by mutableStateOf(saved?.model?.stream == true)
    var key by mutableStateOf("")
    var boundAt by mutableStateOf("")
    var paid by mutableStateOf(saved?.paid == true)
    var share by mutableStateOf(saved?.model?.shareAll == true)
    var catalogConsent by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var dirty by mutableStateOf(false)
    var status by mutableStateOf<Int?>(null)
    var models by mutableStateOf<List<DiscoveredModel>>(emptyList())
    var selecting by mutableStateOf(false)
    var askRemove by mutableStateOf(false)
    fun credential(saved: DynamicProviderRegistry.Profile?) = dynamicDraftKey(key, boundAt, url).ifBlank {
        saved?.credential?.takeIf { key.isBlank() && saved?.model?.baseUrl == BackupModel.address(url) }.orEmpty()
    }
    fun edited() { dirty = true; status = null }
    fun changedConfiguration() { paid = false; share = false; edited() }
    fun saveDraft(registry: DynamicProviderRegistry, saved: DynamicProviderRegistry.Profile?): DynamicProviderRegistry
        .Profile? {
        val length = limit.toIntOrNull()
        if (limit.isNotBlank() && (length == null || length < MIN_CONTEXT_TOKENS)) return null
        return BackupModel.of(name, url, model, input, output)?.copy(stream = stream, contextLimit = length)?.takeIf {
            name.isNotBlank() && name.none(Char::isISOControl) }?.let { validated ->
            val secret = credential(saved)
            val previous = saved
            if (secret.isBlank()) null
            else if (previous == null) registry.add(validated, secret, paid)
            else registry.edit(previous.id, validated, secret, paid)
        }
    }
}

internal class DynamicEditorActions(
    val registry: DynamicProviderRegistry,
    private val savedState: androidx.compose.runtime.MutableState<DynamicProviderRegistry.Profile?>,
    private val draft: DynamicEditorDraft,
    private val context: android.content.Context,
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val changed: () -> Unit
) {
    var saved by savedState
    fun update(profile: DynamicProviderRegistry.Profile?) = with(draft) {
        saved = profile; key = ""; boundAt = ""; dirty = false; changed()
    }
        fun discover() = with(draft) {
            val address = url; val secret = credential(saved)
            busy = true; models = emptyList()
            scope.launch {
                try {
                    ScreenPolicy.attach(context)
                    models = ScreenPolicy.stoppable { ProviderCatalog().discover(address, secret) }
                    selecting = models.isNotEmpty()
                    status = if (selecting) R.string.independence_catalog_ready else R.string
                        .independence_catalog_failed
                } catch (e: CancellationException) { throw e }
                catch (e: CompatibleHttpError) {
                    status = if (e.code == HTTP_UNAUTHORIZED) R.string.independence_bad_key else R.string
                        .independence_catalog_failed
                } catch (_: Exception) { status = R.string.independence_catalog_failed }
                finally { busy = false }
            }
        }

        fun qualify(expected: DynamicProviderRegistry.Profile) = with(draft) {
            busy = true; status = R.string.independence_testing
            scope.launch {
                try {
                    ScreenPolicy.attach(context)
                    val generation = ScreenPolicy.stops
                    val result = ScreenPolicy.stoppable {
                        val verified = if (expected.canVerifyFree) DynamicProviderRuntime.verifyFree(context, expected)
                            ?: return@stoppable ModelExam.Result.BUDGET else expected
                        if (verified !== expected) update(verified)
                        val result = DynamicProviderRuntime.examine(context, verified)
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        if (result == ModelExam.Result.PASSED) {
                            val activated = synchronized(ScreenPolicy) {
                                if (ScreenPolicy.stopped.get() || ScreenPolicy
                                    .stops != generation) throw CancellationException("Stopped")
                                registry.qualify(verified, result, share)
                            }
                            checkNotNull(activated) { "Provider changed" }
                            update(activated)
                        }
                        result
                    }
                    status = examText(result)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { status = R.string.free_first_exam_failed }
                finally { busy = false }
            }
        }
}

@Composable
internal fun dynamicProviderEditor(registry: DynamicProviderRegistry, startingId: String?, changed: () -> Unit,
                                   close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val saved = remember(startingId) { mutableStateOf(startingId?.let { registry.get(it) }) }
    val draft = remember { DynamicEditorDraft(saved.value) }
    val actions = DynamicEditorActions(registry, saved, draft, context, scope, changed)
    AlertDialog(
        onDismissRequest = { if (!draft.busy) close() },
        title = { Text(stringResource(R.string.dynamic_provider_title)) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                editorCatalog(draft, actions)
                editorConfiguration(draft)
                editorSave(draft, actions)
                editorSaved(draft, actions)
                draft.status?.let { Text(stringResource(it)) }
            }
        },
        confirmButton = { TextButton(enabled = !draft.busy, modifier = Modifier.why(WhyNot.working(draft.busy)), onClick = close) { Text(stringResource(R.string
            .action_close)) } }
    )
    editorRemove(draft, actions, changed, close)
}

@Composable
private fun editorCatalog(draft: DynamicEditorDraft, actions: DynamicEditorActions): Unit = with(draft) {
    Text(stringResource(R.string.dynamic_provider_protocol), style = MaterialTheme.typography.bodySmall)
    dynamicField(name, R.string.independence_name to "name", !busy) { name = it; changedConfiguration() }
    dynamicField(url, R.string.independence_url to "url", !busy) {
        key = dynamicDraftKey(key, boundAt, it); url = it; models = emptyList()
        catalogConsent = false; paid = false; share = false; edited()
    }
    dynamicField(key, R.string.independence_key to "key", !busy, secret = true) {
        key = it; boundAt = url; models = emptyList(); catalogConsent = false; paid = false; share = false; edited()
    }
    dynamicToggle(catalogConsent, WhyNot.working(busy), R.string.dynamic_provider_catalog_consent, "catalog-consent") {
        catalogConsent = it }
    TextButton(enabled = dynamicCanDiscover(url, credential(actions.saved), catalogConsent, busy), modifier = Modifier.why(WhyNot.first(busy to WhyNot.WORKING, !dynamicCanDiscover(url, credential(actions.saved), catalogConsent, busy) to tr("اكتب العنوان والمفتاح وأعطِ الموافقة أولاً."))), onClick = { actions
        .discover() }) { Text(stringResource(R.string.independence_discover)) }
    DropdownMenu(expanded = selecting, onDismissRequest = { selecting = false }) {
        models.forEach { picked ->
            DropdownMenuItem(text = { Text(picked.id) }, onClick = {
                model = picked.id
                limit = picked.context?.takeIf { it >= MIN_CONTEXT_TOKENS }?.toString().orEmpty()
                input = picked.inputUsdPerMillion?.toString() ?: "0"
                output = picked.outputUsdPerMillion?.toString() ?: "0"
                paid = false; share = false; edited(); selecting = false
            })
        }
    }
}
@Composable
private fun editorConfiguration(draft: DynamicEditorDraft): Unit = with(draft) {
    dynamicField(model, R.string.independence_model to "model", !busy) { model = it; paid = false; share = false;
        edited() }
    dynamicField(input, R.string.independence_input to "input", !busy) { input = it; changedConfiguration() }
    dynamicField(output, R.string.independence_output to "output", !busy) { output = it; changedConfiguration() }
    dynamicField(limit, R.string.independence_context to "context", !busy) { limit = it; changedConfiguration() }
    dynamicToggle(stream, WhyNot.working(busy), R.string.independence_stream, "stream") { stream = it; changedConfiguration() }
    Text(stringResource(R.string.dynamic_provider_cost_warning), style = MaterialTheme.typography.bodySmall)
    dynamicToggle(paid, WhyNot.working(busy), R.string.dynamic_provider_paid_consent, "paid") { paid = it; share = false; edited() }
}
@Composable
private fun editorSave(draft: DynamicEditorDraft, actions: DynamicEditorActions): Unit = with(draft) {
    TextButton(enabled = !busy, modifier = Modifier.testTag("dynamic-save").why(WhyNot.working(busy)), onClick = {
        val profile = runCatching { saveDraft(actions.registry, actions.saved) }.getOrNull()
        if (profile == null) status = R.string.independence_invalid
        else { actions.update(profile); status = R.string.dynamic_provider_saved }
    }) { Text(stringResource(R.string.dynamic_provider_save)) }
}
@Composable
private fun editorSaved(draft: DynamicEditorDraft, actions: DynamicEditorActions): Unit = with(draft) {
    actions.saved?.let { profile ->
        Text(stringResource(dynamicBilling(profile.billing)) + " · " + stringResource(dynamicState(profile)))
        dynamicProviderHealthText(profile)
        dynamicToggle(share, WhyNot.working(busy), R.string.free_first_private_consent, "share") { share = it }
        TextButton(enabled = !busy && !dirty && (profile.canExamine || profile.canVerifyFree) && share,
            modifier = Modifier.testTag("dynamic-qualify").why(WhyNot.first(busy to WhyNot.WORKING, dirty to tr("احفظ التغييرات أولاً."), !share to tr("أعطِ الموافقة المكتوبة أعلاه أولاً."), true to tr("لا فحص متاح لهذه الخدمة الآن.")).takeUnless { !busy && !dirty && (profile.canExamine || profile.canVerifyFree) && share }), onClick = { actions.qualify(profile) }) { Text(
                stringResource(R.string.free_first_save_test)) }
        TextButton(enabled = !busy && !dirty, modifier = Modifier.testTag("dynamic-toggle").why(WhyNot.first(busy to WhyNot.WORKING, dirty to tr("احفظ التغييرات أولاً."))), onClick = {
            val updated = runCatching { actions.registry.setEnabled(profile.id, !profile.enabled) }.getOrNull()
            if (updated == null) status = R.string.dynamic_provider_storage_error
            else { actions.update(updated); paid = false; share = false; status = R.string.dynamic_provider_saved }
        }) { Text(stringResource(if (profile.enabled) R.string.dynamic_provider_disable else R.string
            .dynamic_provider_enable)) }
        TextButton(enabled = !busy, modifier = Modifier.testTag("dynamic-remove").why(WhyNot.working(busy)), onClick = { askRemove = true }) {
            Text(stringResource(R.string.independence_remove))
        }
    }
}
@Composable
private fun editorRemove(draft: DynamicEditorDraft, actions: DynamicEditorActions, changed: () -> Unit,
                         close: () -> Unit): Unit = with(draft) {
    if (askRemove) AlertDialog(onDismissRequest = { askRemove = false },
        title = { Text(stringResource(R.string.dynamic_provider_remove_confirm)) },
        confirmButton = { TextButton(modifier = Modifier.testTag("dynamic-confirm-remove"), onClick = {
            val id = actions.saved?.id
            if (id != null && runCatching { actions.registry.remove(id) }.isSuccess) { askRemove = false; changed();
                close() }
            else { askRemove = false; status = R.string.dynamic_provider_storage_error }
        }) { Text(stringResource(R.string.independence_remove)) } },
        dismissButton = { TextButton(onClick = { askRemove = false }) { Text(stringResource(R.string.action_close)) } })
}
@Composable
private fun dynamicField(value: String, field: Pair<Int, String>, enabled: Boolean,
                         secret: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(value, change, modifier = Modifier.testTag("dynamic-${field.second}").why(WhyNot.working(!enabled)), enabled = enabled,
        singleLine = true,
        label = { Text(stringResource(field.first)) },
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)
}

