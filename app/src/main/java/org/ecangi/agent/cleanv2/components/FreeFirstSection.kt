package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.provider.FreeProviderPolicy
import org.ecangi.agent.iaaa.provider.FreeProviderProfiles
import org.ecangi.agent.iaaa.provider.FreeProviderSlot

/** Shared UI admission rule: an owner checkbox cannot override the provider billing guard. */
internal fun freeProfileCanQualify(slot: FreeProviderSlot, confirmedFree: Boolean, busy: Boolean): Boolean =
    !busy && confirmedFree && slot.zeroPriceRequestSupported

internal fun freeProfileWhyNot(slot: FreeProviderSlot, confirmedFree: Boolean, busy: Boolean): String? =
    WhyNot.first(busy to WhyNot.WORKING, !confirmedFree to tr("أكّد أولاً أن الحساب مجاني."),
        !slot.zeroPriceRequestSupported to tr("لا فحص متاح لهذه الخدمة الآن."))

@Composable
internal fun freeFirstSection() {
    val context = LocalContext.current.applicationContext
    val profiles = remember(context) { FreeProviderProfiles(context) }
    val policy = remember(context) { FreeProviderPolicy(context) }
    var records by remember { mutableStateOf(FreeProviderSlot.entries.associateWith(profiles::read)) }
    val changes by FreeProviderPolicy.changes.collectAsState()
    val mode = remember(changes) { policy.mode }
    var chosen by remember { mutableStateOf<FreeProviderSlot?>(null) }
    Text(stringResource(R.string.free_first_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.free_first_help), style = MaterialTheme.typography.bodySmall)
    Text(stringResource(R.string.provider_mode_title), style = MaterialTheme.typography.titleSmall)
    providerModeChoices(policy, mode, services = listOf(records, changes))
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
        freeProfileDialog(slot, profiles) {
            records = FreeProviderSlot.entries.associateWith(profiles::read)
            chosen = null
        }
    }
}

@Composable
internal fun freeToggle(checked: Boolean, whyNot: String?, text: String, tag: String? = null, change: (Boolean) ->
    Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Switch(checked, change, modifier = (if (tag == null) Modifier else Modifier.testTag(tag)).named(text).why(whyNot),
            enabled = whyNot == null)
    }
}

