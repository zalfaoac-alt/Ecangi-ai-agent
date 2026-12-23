package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import org.ecangi.agent.iaaa.provider.FreeProviderPolicy
import org.ecangi.agent.iaaa.provider.ProviderCatalog
import org.ecangi.agent.iaaa.provider.CompatibleHttpError
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.spend.SpendMeter

// Even a different path on the same server may represent another account or key scope.
internal fun dynamicDraftKey(key: String, boundAt: String, destination: String): String =
    key.takeIf { BackupModel.address(boundAt)?.let { it == BackupModel.address(destination) } == true }.orEmpty()

internal fun dynamicCanDiscover(address: String, key: String, authorized: Boolean, busy: Boolean): Boolean =
    !busy && authorized && BackupModel.address(address) != null && key.isNotBlank() && key.all { it in '!'..'~' }

@Composable
internal fun dynamicProviderSection() {
    val context = LocalContext.current.applicationContext
    val registry = remember(context) { DynamicProviderRegistry(context) }
    val policy = remember(context) { FreeProviderPolicy(context) }
    var automatic by remember { mutableStateOf(policy.enabled) }
    var toggleFailed by remember { mutableStateOf(false) }
    var profiles by remember { mutableStateOf(runCatching { registry.list() }.getOrNull()) }
    var editor by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    fun refresh() { profiles = runCatching { registry.list() }.getOrNull(); automatic = policy.enabled }
    Text(stringResource(R.string.dynamic_provider_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.dynamic_provider_help), style = MaterialTheme.typography.bodySmall)
    if (profiles == null || toggleFailed) Text(stringResource(R.string.dynamic_provider_storage_error))
    DynamicToggle(automatic, automatic || profiles.orEmpty().any { it.eligible }, R.string.free_first_enable, "automatic") { on ->
        toggleFailed = runCatching { policy.enable(on) }.isFailure; automatic = policy.enabled
    }
    TextButton(enabled = profiles != null, modifier = Modifier.testTag("dynamic-add"), onClick = {
        selected = null; editor = true
    }) { Text(stringResource(R.string.dynamic_provider_add)) }
    profiles.orEmpty().forEach { profile ->
        TextButton(onClick = { selected = profile.id; editor = true }) {
            Text(profile.model.name + " · " + profile.model.model)
        }
        Text(stringResource(dynamicBilling(profile.billing)) + " · " +
            stringResource(dynamicState(profile)), style = MaterialTheme.typography.bodySmall)
        DynamicProviderHealthText(profile)
    }
    if (editor) DynamicProviderEditor(registry, selected, changed = ::refresh) {
        editor = false; refresh()
    }
}

@Composable
private fun DynamicProviderHealthText(profile: DynamicProviderRegistry.Profile) {
    val h = profile.health
    val context = LocalContext.current.applicationContext
    val status = SpendMeter.Store(context).status(DynamicProviderRuntime.account(profile))
    Text(stringResource(R.string.dynamic_provider_spend, SpendMeter.usd(status.day), SpendMeter.usd(status.month)),
        style = MaterialTheme.typography.bodySmall)
    if (status.unknownToday || status.unknownMonth) Text(stringResource(R.string.dynamic_provider_spend_unknown))
    Text(stringResource(R.string.dynamic_provider_health, h.estimateMillis.takeIf { it > 0 }?.toString() ?: "—", h.failures),
        style = MaterialTheme.typography.bodySmall)
    if (h.quotaRemaining != null && h.quotaLimit != null) {
        val checked = java.time.format.DateTimeFormatter.ofPattern("MMM d, h:mm a", java.util.Locale.ENGLISH)
            .withZone(java.time.ZoneId.of("Asia/Beirut")).format(java.time.Instant.ofEpochMilli(h.quotaCheckedAtMillis))
        Text(stringResource(R.string.dynamic_provider_quota, h.quotaRemaining, h.quotaLimit, checked),
            style = MaterialTheme.typography.bodySmall)
    }
    if (h.blockedUntilMillis == Long.MAX_VALUE) Text(stringResource(R.string.dynamic_provider_suspended))
    else if (h.blockedUntilMillis > System.currentTimeMillis()) {
        val formatter = java.time.format.DateTimeFormatter.ofPattern("MMM d, h:mm a", java.util.Locale.ENGLISH)
            .withZone(java.time.ZoneId.of("Asia/Beirut"))
        Text(stringResource(R.string.dynamic_provider_retry_at,
            formatter.format(java.time.Instant.ofEpochMilli(h.blockedUntilMillis))), style = MaterialTheme.typography.bodySmall)
    }
}

private fun dynamicBilling(billing: DynamicProviderRegistry.Billing): Int = when (billing) {
    DynamicProviderRegistry.Billing.FREE -> R.string.dynamic_provider_free
    DynamicProviderRegistry.Billing.PAID -> R.string.dynamic_provider_paid
    DynamicProviderRegistry.Billing.MIXED -> R.string.dynamic_provider_mixed
    DynamicProviderRegistry.Billing.UNKNOWN -> R.string.dynamic_provider_unknown
}

private fun dynamicState(profile: DynamicProviderRegistry.Profile): Int = when {
    !profile.enabled -> R.string.dynamic_provider_disabled
    profile.eligible -> R.string.dynamic_provider_ready
    else -> R.string.dynamic_provider_unqualified
}

@Composable
private fun DynamicProviderEditor(registry: DynamicProviderRegistry, startingId: String?, changed: () -> Unit, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var saved by remember(startingId) { mutableStateOf(startingId?.let { registry.get(it) }) }
    var name by remember { mutableStateOf(saved?.model?.name.orEmpty()) }
    var url by remember { mutableStateOf(saved?.model?.baseUrl.orEmpty()) }
    var model by remember { mutableStateOf(saved?.model?.model.orEmpty()) }
    var input by remember { mutableStateOf(saved?.model?.prices?.input?.toString() ?: "0") }
    var output by remember { mutableStateOf(saved?.model?.prices?.output?.toString() ?: "0") }
    var limit by remember { mutableStateOf(saved?.model?.contextLimit?.toString().orEmpty()) }
    var stream by remember { mutableStateOf(saved?.model?.stream == true) }
    var key by remember { mutableStateOf("") }
    var boundAt by remember { mutableStateOf("") }
    var paid by remember { mutableStateOf(saved?.paid == true) }
    var share by remember { mutableStateOf(saved?.model?.shareAll == true) }
    var catalogConsent by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var dirty by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Int?>(null) }
    var models by remember { mutableStateOf<List<DiscoveredModel>>(emptyList()) }
    var selecting by remember { mutableStateOf(false) }
    var askRemove by remember { mutableStateOf(false) }
    fun credential() = dynamicDraftKey(key, boundAt, url).ifBlank {
        saved?.credential?.takeIf { key.isBlank() && saved?.model?.baseUrl == BackupModel.address(url) }.orEmpty()
    }
    fun edited() { dirty = true; status = null }
    fun changedConfiguration() { paid = false; share = false; edited() }
    fun saveDraft(): DynamicProviderRegistry.Profile? {
        val length = limit.toIntOrNull()
        if (limit.isNotBlank() && (length == null || length < 1024)) return null
        val draft = BackupModel.of(name, url, model, input, output)?.copy(stream = stream, contextLimit = length) ?: return null
        if (name.isBlank() || name.any(Char::isISOControl)) return null
        val secret = credential()
        if (secret.isBlank()) return null
        val previous = saved
        return if (previous == null) registry.add(draft, secret, paid)
            else registry.edit(previous.id, draft, secret, paid)
    }
    fun update(profile: DynamicProviderRegistry.Profile?) {
        saved = profile; key = ""; boundAt = ""; dirty = false; changed()
    }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(stringResource(R.string.dynamic_provider_title)) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.dynamic_provider_protocol), style = MaterialTheme.typography.bodySmall)
                DynamicField(name, R.string.independence_name, "name", !busy) { name = it; changedConfiguration() }
                DynamicField(url, R.string.independence_url, "url", !busy) {
                    key = dynamicDraftKey(key, boundAt, it); url = it; models = emptyList()
                    catalogConsent = false; paid = false; share = false; edited()
                }
                DynamicField(key, R.string.independence_key, "key", !busy, secret = true) {
                    key = it; boundAt = url; models = emptyList(); catalogConsent = false; paid = false; share = false; edited()
                }
                DynamicToggle(catalogConsent, !busy, R.string.dynamic_provider_catalog_consent, "catalog-consent") { catalogConsent = it }
                TextButton(enabled = dynamicCanDiscover(url, credential(), catalogConsent, busy), onClick = {
                    val address = url; val secret = credential()
                    busy = true; models = emptyList()
                    scope.launch {
                        try {
                            ScreenPolicy.attach(context)
                            models = ScreenPolicy.stoppable { ProviderCatalog().discover(address, secret) }
                            selecting = models.isNotEmpty()
                            status = if (selecting) R.string.independence_catalog_ready else R.string.independence_catalog_failed
                        } catch (e: CancellationException) { throw e }
                        catch (e: CompatibleHttpError) {
                            status = if (e.code == 401) R.string.independence_bad_key else R.string.independence_catalog_failed
                        } catch (_: Exception) { status = R.string.independence_catalog_failed }
                        finally { busy = false }
                    }
                }) { Text(stringResource(R.string.independence_discover)) }
                DropdownMenu(expanded = selecting, onDismissRequest = { selecting = false }) {
                    models.forEach { picked ->
                        DropdownMenuItem(text = { Text(picked.id) }, onClick = {
                            model = picked.id
                            limit = picked.context?.takeIf { it >= 1024 }?.toString().orEmpty()
                            input = picked.inputUsdPerMillion?.toString() ?: "0"
                            output = picked.outputUsdPerMillion?.toString() ?: "0"
                            paid = false; share = false; edited(); selecting = false
                        })
                    }
                }
                DynamicField(model, R.string.independence_model, "model", !busy) { model = it; paid = false; share = false; edited() }
                DynamicField(input, R.string.independence_input, "input", !busy) { input = it; changedConfiguration() }
                DynamicField(output, R.string.independence_output, "output", !busy) { output = it; changedConfiguration() }
                DynamicField(limit, R.string.independence_context, "context", !busy) { limit = it; changedConfiguration() }
                DynamicToggle(stream, !busy, R.string.independence_stream, "stream") { stream = it; changedConfiguration() }
                Text(stringResource(R.string.dynamic_provider_cost_warning), style = MaterialTheme.typography.bodySmall)
                DynamicToggle(paid, !busy, R.string.dynamic_provider_paid_consent, "paid") { paid = it; share = false; edited() }
                TextButton(enabled = !busy, modifier = Modifier.testTag("dynamic-save"), onClick = {
                    val profile = runCatching { saveDraft() }.getOrNull()
                    if (profile == null) status = R.string.independence_invalid
                    else { update(profile); status = R.string.dynamic_provider_saved }
                }) { Text(stringResource(R.string.dynamic_provider_save)) }
                saved?.let { profile ->
                    Text(stringResource(dynamicBilling(profile.billing)) + " · " + stringResource(dynamicState(profile)))
                    DynamicProviderHealthText(profile)
                    DynamicToggle(share, !busy, R.string.free_first_private_consent, "share") { share = it }
                    TextButton(enabled = !busy && !dirty && (profile.canExamine || profile.canVerifyFree) && share,
                        modifier = Modifier.testTag("dynamic-qualify"), onClick = {
                            val expected = profile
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
                                                if (ScreenPolicy.stopped.get() || ScreenPolicy.stops != generation) throw CancellationException("Stopped")
                                                registry.qualify(verified, result, share)
                                            }
                                            if (activated == null) throw IllegalStateException("Provider changed")
                                            update(activated)
                                        }
                                        result
                                    }
                                    status = examText(result)
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { status = R.string.free_first_exam_failed }
                                finally { busy = false }
                            }
                        }) { Text(stringResource(R.string.free_first_save_test)) }
                    TextButton(enabled = !busy && !dirty, modifier = Modifier.testTag("dynamic-toggle"), onClick = {
                        val updated = runCatching { registry.setEnabled(profile.id, !profile.enabled) }.getOrNull()
                        if (updated == null) status = R.string.dynamic_provider_storage_error
                        else { update(updated); paid = false; share = false; status = R.string.dynamic_provider_saved }
                    }) { Text(stringResource(if (profile.enabled) R.string.dynamic_provider_disable else R.string.dynamic_provider_enable)) }
                    TextButton(enabled = !busy, modifier = Modifier.testTag("dynamic-remove"), onClick = { askRemove = true }) {
                        Text(stringResource(R.string.independence_remove))
                    }
                }
                status?.let { Text(stringResource(it)) }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = close) { Text(stringResource(R.string.action_close)) } }
    )
    if (askRemove) AlertDialog(onDismissRequest = { askRemove = false },
        title = { Text(stringResource(R.string.dynamic_provider_remove_confirm)) },
        confirmButton = { TextButton(modifier = Modifier.testTag("dynamic-confirm-remove"), onClick = {
            val id = saved?.id
            if (id != null && runCatching { registry.remove(id) }.isSuccess) { askRemove = false; changed(); close() }
            else { askRemove = false; status = R.string.dynamic_provider_storage_error }
        }) { Text(stringResource(R.string.independence_remove)) } },
        dismissButton = { TextButton(onClick = { askRemove = false }) { Text(stringResource(R.string.action_close)) } })
}

@Composable
private fun DynamicField(value: String, label: Int, tag: String, enabled: Boolean, secret: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(value, change, modifier = Modifier.testTag("dynamic-$tag"), enabled = enabled, singleLine = true,
        label = { Text(stringResource(label)) },
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)
}

@Composable
private fun DynamicToggle(value: Boolean, enabled: Boolean, label: Int, tag: String, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Switch(value, change, modifier = Modifier.testTag("dynamic-$tag"), enabled = enabled)
    }
}
