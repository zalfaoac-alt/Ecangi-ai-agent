package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.ecangi.agent.iaaa.provider.FreeProviderPolicy
import org.ecangi.agent.iaaa.provider.FreeProviderProfile
import org.ecangi.agent.iaaa.provider.FreeProviderProfiles
import org.ecangi.agent.iaaa.provider.FreeProviderRuntime
import org.ecangi.agent.iaaa.provider.FreeProviderSlot
import org.ecangi.agent.iaaa.provider.ProviderCatalog
import org.ecangi.agent.iaaa.provider.DiscoveredModel
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject

/** Shared UI admission rule: an owner checkbox cannot override the provider billing guard. */
internal fun freeProfileCanQualify(slot: FreeProviderSlot, confirmedFree: Boolean, busy: Boolean): Boolean =
    !busy && confirmedFree && slot.zeroPriceRequestSupported

@Composable
internal fun freeFirstSection() {
    val context = LocalContext.current.applicationContext
    val profiles = remember(context) { FreeProviderProfiles(context) }
    val policy = remember(context) { FreeProviderPolicy(context) }
    var records by remember { mutableStateOf(FreeProviderSlot.entries.associateWith(profiles::read)) }
    var enabled by remember { mutableStateOf(policy.enabled) }
    var paid by remember { mutableStateOf(policy.paidAllowed) }
    var chosen by remember { mutableStateOf<FreeProviderSlot?>(null) }
    var failed by remember { mutableStateOf(false) }
    Text(stringResource(R.string.free_first_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.free_first_help), style = MaterialTheme.typography.bodySmall)
    FreeToggle(enabled, enabled || (records.values.any { it?.eligibleForPrivateContext == true } ||
        org.ecangi.agent.iaaa.provider.DynamicProviderRegistry(context).list().any { it.eligible }),
        stringResource(R.string.free_first_enable)) { on ->
        failed = runCatching { policy.enable(on) }.isFailure; enabled = policy.enabled
    }
    FreeToggle(paid, true, stringResource(R.string.free_first_paid)) { on ->
        failed = runCatching { policy.allowPaid(on) }.isFailure; paid = policy.paidAllowed
    }
    if (failed) Text(stringResource(R.string.free_first_save_error))
    FreeProviderSlot.entries.forEach { slot ->
        val profile = records[slot]
        TextButton(onClick = { chosen = slot }) {
            Text(slot.label + " · " + (profile?.model?.model ?: stringResource(R.string.free_first_not_configured)))
        }
        if (!slot.zeroPriceRequestSupported) Text(stringResource(R.string.free_first_cost_unverified),
            style = MaterialTheme.typography.bodySmall)
        else if (profile != null) Text(stringResource(if (profile.eligibleForPrivateContext)
            R.string.free_first_ready else if (slot == FreeProviderSlot.GEMINI) R.string.free_first_public_ready
            else R.string.free_first_private_disabled), style = MaterialTheme.typography.bodySmall)
    }
    chosen?.let { slot ->
        FreeProfileDialog(slot, profiles) {
            records = FreeProviderSlot.entries.associateWith(profiles::read)
            chosen = null; paid = policy.paidAllowed
        }
    }
}

@Composable
private fun FreeToggle(checked: Boolean, enabled: Boolean, text: String, tag: String? = null, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Switch(checked, change, modifier = if (tag == null) Modifier else Modifier.testTag(tag), enabled = enabled)
    }
}

@Composable
private fun FreeProfileDialog(slot: FreeProviderSlot, profiles: FreeProviderProfiles, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var saved by remember(slot) { mutableStateOf(profiles.read(slot)) }
    var account by remember(slot) { mutableStateOf(saved?.model?.baseUrl?.substringAfter("/accounts/", "")?.substringBefore('/').orEmpty()) }
    var model by remember(slot) { mutableStateOf(saved?.model?.model ?: slot.defaultModel) }
    var key by remember(slot) { mutableStateOf("") }
    var confirmedFree by remember(slot) { mutableStateOf(false) }
    var privateConsent by remember(slot) { mutableStateOf(saved?.eligibleForPrivateContext == true) }
    var busy by remember(slot) { mutableStateOf(false) }
    var status by remember(slot) { mutableStateOf<Int?>(null) }
    var options by remember(slot) { mutableStateOf<List<DiscoveredModel>>(emptyList()) }
    var showOptions by remember(slot) { mutableStateOf(false) }
    var question by remember(slot) { mutableStateOf("") }
    var reply by remember(slot) { mutableStateOf("") }
    AlertDialog(onDismissRequest = { if (!busy) close() },
        title = { Text(slot.label) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.free_first_plan_warning), style = MaterialTheme.typography.bodySmall)
                if (!slot.zeroPriceRequestSupported) Text(stringResource(R.string.free_first_cost_unverified),
                    Modifier.testTag("free-cost-unverified-dialog"), style = MaterialTheme.typography.bodySmall)
                if (slot == FreeProviderSlot.CLOUDFLARE) OutlinedTextField(account, {
                    account = it; key = ""; confirmedFree = false; options = emptyList()
                }, enabled = !busy, label = { Text(stringResource(R.string.free_first_account)) }, singleLine = true)
                Text(slot.endpoint(account).orEmpty(), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(model, { model = it; confirmedFree = false },
                    enabled = !busy, label = { Text(stringResource(R.string.independence_model)) }, singleLine = true)
                if (slot == FreeProviderSlot.OPEN_ROUTER) Text(stringResource(R.string.free_first_router_hint))
                OutlinedTextField(key, { key = it; confirmedFree = false; options = emptyList() }, enabled = !busy,
                    label = { Text(stringResource(R.string.independence_key)) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation())
                FreeToggle(confirmedFree, !busy, stringResource(R.string.free_first_plan_confirm), "free-plan-confirm") { confirmedFree = it }
                if (slot != FreeProviderSlot.CLOUDFLARE) {
                    TextButton(enabled = confirmedFree && !busy, onClick = {
                        val address = slot.endpoint()
                        val credential = key.trim().ifBlank { saved?.takeIf { it.model.baseUrl == address }?.credential.orEmpty() }
                        if (address == null || credential.isBlank()) status = R.string.independence_invalid
                        else {
                            busy = true; options = emptyList()
                            scope.launch {
                                try {
                                    ScreenPolicy.attach(context)
                                    options = ScreenPolicy.stoppable { ProviderCatalog().discover(address, credential) }
                                        .filter { slot != FreeProviderSlot.OPEN_ROUTER ||
                                            (it.id.endsWith(":free") && it.inputUsdPerMillion == 0.0 && it.outputUsdPerMillion == 0.0) }
                                    showOptions = options.isNotEmpty()
                                    status = if (showOptions) R.string.independence_catalog_ready else R.string.independence_catalog_failed
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { status = R.string.independence_catalog_failed }
                                finally { busy = false }
                            }
                        }
                    }) { Text(stringResource(R.string.independence_discover)) }
                    DropdownMenu(expanded = showOptions, onDismissRequest = { showOptions = false }) {
                        options.forEach { item ->
                            DropdownMenuItem(text = { Text(item.id) }, onClick = {
                                model = item.id; showOptions = false
                            })
                        }
                    }
                } else {
                    TextButton(enabled = !busy, onClick = { model = "@cf/google/gemma-4-26b-a4b-it"; confirmedFree = false }) {
                        Text("Gemma 4 26B")
                    }
                    TextButton(enabled = !busy, onClick = { model = "@cf/zai-org/glm-4.7-flash"; confirmedFree = false }) {
                        Text("GLM-4.7-Flash")
                    }
                }
                if (slot != FreeProviderSlot.GEMINI) FreeToggle(privateConsent, !busy,
                    stringResource(R.string.free_first_private_consent)) { privateConsent = it }
                else Text(stringResource(R.string.free_first_gemini_notice), style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = freeProfileCanQualify(slot, confirmedFree, busy), onClick = {
                    // A saved key may only be re-used for exactly the same origin/account.
                    val credential = key.trim().ifBlank { saved?.takeIf { it.model.baseUrl == slot.endpoint(account) }?.credential.orEmpty() }
                    val draft = FreeProviderProfile.draft(slot, account, model, credential, confirmedFree)
                    if (draft == null) status = R.string.independence_invalid
                    else {
                        busy = true; status = R.string.independence_testing
                        val share = privateConsent
                        scope.launch {
                            try {
                                ScreenPolicy.attach(context)
                                val tested = ScreenPolicy.stoppable { withContext(Dispatchers.IO) {
                                    FreeProviderRuntime.examine(context, draft)
                                } }
                                if (tested == null) status = R.string.free_first_exam_failed
                                else {
                                    profiles.save(tested.withPrivateConsent(share))
                                    saved = profiles.read(slot); key = ""; confirmedFree = false
                                    status = R.string.independence_passed
                                }
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { status = R.string.free_first_exam_failed }
                            finally { busy = false }
                        }
                    }
                }) { Text(stringResource(R.string.free_first_save_test)) }
                status?.let { Text(stringResource(it)) }
                if (saved != null) TextButton(enabled = !busy, onClick = {
                    val result = runCatching { profiles.remove(slot) }
                    if (result.isSuccess) {
                        saved = null; key = ""; confirmedFree = false; privateConsent = false; reply = ""
                        status = null
                    } else status = R.string.free_first_save_error
                }) { Text(stringResource(R.string.independence_remove)) }
                if (slot == FreeProviderSlot.GEMINI && saved?.eligible == true) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(question, { question = it }, enabled = !busy,
                        label = { Text(stringResource(R.string.free_first_public_question)) })
                    TextButton(enabled = freeProfileCanQualify(slot, confirmedFree, busy) && question.isNotBlank(), onClick = {
                        val profile = saved ?: return@TextButton
                        val text = OutboundPolicy.clean(question)
                        reply = ""; busy = true
                        scope.launch {
                            try {
                                ScreenPolicy.attach(context)
                                reply = ScreenPolicy.stoppable { withContext(Dispatchers.IO) {
                                    val provider = FreeProviderRuntime.provider(context, profile) {
                                        if (!profiles.current(profile)) throw ProviderFailure.Unavailable("Provider changed")
                                    }
                                    provider.complete(JSONArray().put(JSONObject().put("role", "user").put("content", text)),
                                        JSONArray(), "none").content.orEmpty()
                                } }
                                confirmedFree = false
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { status = R.string.free_first_exam_failed }
                            finally { busy = false }
                        }
                    }) { Text(stringResource(R.string.free_first_public_ask)) }
                    if (reply.isNotBlank()) Text(reply)
                }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = close) { Text(stringResource(R.string.action_close)) } })
}
