package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.ecangi.agent.iaaa.provider.FreeModelSearch
import org.ecangi.agent.iaaa.provider.FreeProviderProfile
import org.ecangi.agent.iaaa.provider.FreeProviderProfiles
import org.ecangi.agent.iaaa.provider.FreeProviderRuntime
import org.ecangi.agent.iaaa.provider.FreeProviderSlot
import org.ecangi.agent.iaaa.provider.ModelExam
import org.ecangi.agent.iaaa.provider.ProviderCatalog
import org.ecangi.agent.iaaa.provider.DiscoveredModel
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject

internal class FreeProfileDialog(slot: FreeProviderSlot, initial: FreeProviderProfile?) {
    var saved by mutableStateOf(initial)
    var account by mutableStateOf(saved?.model?.baseUrl?.substringAfter("/accounts/", "")?.substringBefore('/').orEmpty(
        ))
    var model by mutableStateOf(saved?.model?.model ?: slot.defaultModel)
    var key by mutableStateOf("")
    var confirmedFree by mutableStateOf(false)
    var privateConsent by mutableStateOf(saved?.eligibleForPrivateContext == true)
    var busy by mutableStateOf(false)
    var status by mutableStateOf<Int?>(null)
    var options by mutableStateOf<List<DiscoveredModel>>(emptyList())
    var showOptions by mutableStateOf(false)
    var question by mutableStateOf("")
    var reply by mutableStateOf("")
    var trying by mutableStateOf("")
}

internal class FreeDialogActions(private val slot: FreeProviderSlot, val profiles: FreeProviderProfiles,
                               private val context: android.content.Context,
                               private val scope: kotlinx.coroutines.CoroutineScope,
                               private val draftState: FreeProfileDialog) {
        fun discover(): Unit = with(draftState) {
            val address = slot.endpoint()
            val credential = key.trim().ifBlank { saved?.takeIf { it.model.baseUrl == address }?.credential.orEmpty() }
            if (address == null || credential.isBlank()) status = R.string.independence_invalid
            else {
                busy = true; options = emptyList()
                scope.launch {
                    try {
                        ScreenPolicy.attach(context)
                        options = ScreenPolicy.stoppable { if (slot == FreeProviderSlot.OPEN_ROUTER)
                            ProviderCatalog().discoverFree(address, credential)
                            else ProviderCatalog().discover(address, credential) }
                        showOptions = options.isNotEmpty()
                        status = if (showOptions) R.string.independence_catalog_ready else R.string
                            .independence_catalog_failed
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { status = R.string.independence_catalog_failed }
                    finally { busy = false }
                }
            }
        }

        fun qualify(): Unit = with(draftState) {
            // A saved key may only be re-used for exactly the same origin/account.
            val credential = key.trim().ifBlank {
                saved?.takeIf { it.model.baseUrl == slot.endpoint(account) }?.credential.orEmpty()
            }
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
                        keep(tested, share)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { status = R.string.free_first_exam_failed }
                    finally { busy = false }
                }
            }
        }

        /** The reason is shown exactly; only a passed test changes what is saved. */
        private fun keep(tested: FreeProviderRuntime.Examination, share: Boolean): Unit = with(draftState) {
            tested.profile?.let {
                profiles.save(it.withPrivateConsent(share))
                saved = profiles.read(slot); model = it.model.model; key = ""; confirmedFree = false
            }
            status = examText(tested.result)
        }

        /** One tap: reads the free list and tests its suitable models one after another until one passes. */
        fun findWorking(): Unit = with(draftState) {
            val address = slot.endpoint()
            val credential = key.trim().ifBlank { saved?.takeIf { it.model.baseUrl == address }?.credential.orEmpty() }
            if (address == null || credential.isBlank()) { status = R.string.independence_invalid; return@with }
            val share = privateConsent
            busy = true; status = R.string.independence_testing
            scope.launch {
                try {
                    ScreenPolicy.attach(context)
                    val tested = ScreenPolicy.stoppable { withContext(Dispatchers.IO) {
                        val found = ProviderCatalog().discoverFree(address, credential)
                            .filter { it.keepsNothing != false }
                            .mapNotNull { FreeProviderProfile.draft(slot, account, it.id, credential, true) }
                        FreeModelSearch.firstThatPasses(context, found) { trying = it.model.model }
                    } }
                    keep(tested, share)
                    if (tested.result == ModelExam.Result.NO_ROUTE) status = R.string.free_first_none_passed
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { status = R.string.independence_unreachable }
                finally { busy = false; trying = "" }
            }
        }

        fun probe(): Unit = with(draftState) {
            val profile = saved ?: return@with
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
        }
}

@Composable
internal fun freeProfileDialog(slot: FreeProviderSlot, profiles: FreeProviderProfiles, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val draft = remember(slot) { FreeProfileDialog(slot, profiles.read(slot)) }
    val actions = FreeDialogActions(slot, profiles, context, scope, draft)
    AlertDialog(onDismissRequest = { if (!draft.busy) close() },
        title = { Text(slot.label) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                freeForm(slot, draft)
                freeCatalog(slot, draft, actions)
                freeQualification(slot, draft, actions)
                freePublicProbe(slot, draft, actions)
            }
        },
        confirmButton = { TextButton(enabled = !draft.busy, modifier = Modifier.why(WhyNot.working(draft.busy)), onClick = close) { Text(stringResource(R.string
            .action_close)) } })
}

@Composable
private fun freeForm(slot: FreeProviderSlot, draft: FreeProfileDialog): Unit = with(draft) {
    Text(stringResource(R.string.free_first_plan_warning), style = MaterialTheme.typography.bodySmall)
    if (!slot.zeroPriceRequestSupported) Text(stringResource(R.string.free_first_cost_unverified),
        Modifier.testTag("free-cost-unverified-dialog"), style = MaterialTheme.typography.bodySmall)
    if (slot == FreeProviderSlot.CLOUDFLARE) OutlinedTextField(account, {
        account = it; key = ""; confirmedFree = false; options = emptyList()
    }, enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), label = { Text(stringResource(R.string.free_first_account)) }, singleLine = true)
    Text(slot.endpoint(account).orEmpty(), style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(model, { model = it; confirmedFree = false },
        enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), label = { Text(stringResource(R.string.independence_model)) }, singleLine = true)
    if (slot == FreeProviderSlot.OPEN_ROUTER) Text(stringResource(R.string.free_first_router_hint))
    OutlinedTextField(key, { key = it; confirmedFree = false; options = emptyList() }, enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)),
        label = { Text(stringResource(R.string.independence_key)) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation())
    freeToggle(confirmedFree, WhyNot.working(busy), stringResource(R.string.free_first_plan_confirm), "free-plan-confirm") {
        confirmedFree = it }
}
/** A model of the list, with what is known about keeping his text. */
@Composable
private fun catalogRow(item: DiscoveredModel) = Column {
    Text(item.id)
    item.keepsNothing?.let { Text(stringResource(if (it) R.string.free_first_keeps_nothing
        else R.string.free_first_may_store), style = MaterialTheme.typography.labelSmall) }
}

@Composable
private fun freeCatalog(slot: FreeProviderSlot, draft: FreeProfileDialog, actions: FreeDialogActions): Unit = with(
    draft) {
    if (slot != FreeProviderSlot.CLOUDFLARE) {
        TextButton(enabled = confirmedFree && !busy, modifier = Modifier.why(WhyNot.first(busy to WhyNot.WORKING, !confirmedFree to tr("أكّد أولاً أن الحساب مجاني."))), onClick = { actions.discover() }) { Text(stringResource(R.string
            .independence_discover)) }
        if (slot == FreeProviderSlot.OPEN_ROUTER) TextButton(enabled = confirmedFree && !busy,
            modifier = Modifier.testTag("free-find").why(WhyNot.first(busy to WhyNot.WORKING, !confirmedFree to tr("أكّد أولاً أن الحساب مجاني."))), onClick = { actions.findWorking() }) {
            Text(stringResource(R.string.free_first_find))
        }
        if (trying.isNotBlank()) Text(stringResource(R.string.free_first_trying, trying))
        DropdownMenu(expanded = showOptions, onDismissRequest = { showOptions = false }) {
            options.forEach { item ->
                DropdownMenuItem(text = { catalogRow(item) }, onClick = {
                    model = item.id; showOptions = false
                })
            }
        }
    } else {
        TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { model = "@cf/google/gemma-4-26b-a4b-it"; confirmedFree = false }) {
            Text("Gemma 4 26B")
        }
        TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { model = "@cf/zai-org/glm-4.7-flash"; confirmedFree = false }) {
            Text("GLM-4.7-Flash")
        }
    }
}
@Composable
private fun freeQualification(slot: FreeProviderSlot, draft: FreeProfileDialog, actions: FreeDialogActions): Unit =
    with(draft) {
    if (slot != FreeProviderSlot.GEMINI) freeToggle(privateConsent, WhyNot.working(busy),
        stringResource(R.string.free_first_private_consent)) { privateConsent = it }
    else Text(stringResource(R.string.free_first_gemini_notice), style = MaterialTheme.typography.bodySmall)
    TextButton(enabled = freeProfileCanQualify(slot, confirmedFree, busy), modifier = Modifier.why(freeProfileWhyNot(slot, confirmedFree, busy)), onClick = { actions.qualify() }) { Text(
        stringResource(R.string.free_first_save_test)) }
    status?.let { Text(stringResource(it)) }
    if (saved != null) TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = {
        val result = runCatching { actions.profiles.remove(slot) }
        if (result.isSuccess) {
            saved = null; key = ""; confirmedFree = false; privateConsent = false; reply = ""
            status = null
        } else status = R.string.free_first_save_error
    }) { Text(stringResource(R.string.independence_remove)) }
}
@Composable
private fun freePublicProbe(slot: FreeProviderSlot, draft: FreeProfileDialog, actions: FreeDialogActions): Unit = with(
    draft) {
    if (slot == FreeProviderSlot.GEMINI && saved?.eligible == true) {
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(question, { question = it }, enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)),
            label = { Text(stringResource(R.string.free_first_public_question)) })
        TextButton(enabled = freeProfileCanQualify(slot, confirmedFree, busy) && question.isNotBlank(), modifier = Modifier.why(freeProfileWhyNot(slot, confirmedFree, busy) ?: WhyNot.first(question.isBlank() to tr("اكتب السؤال أولاً."))), onClick = {
            actions.probe() }) { Text(stringResource(R.string.free_first_public_ask)) }
        if (reply.isNotBlank()) Text(reply)
    }
}
