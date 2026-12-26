package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.Formats
import org.ecangi.agent.iaaa.provider.list

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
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
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.provider.BackupModel
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.ecangi.agent.iaaa.provider.DynamicProviderRuntime
import org.ecangi.agent.iaaa.provider.FreeProviderPolicy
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
    var profiles by remember { mutableStateOf(runCatching { registry.list() }.getOrNull()) }
    var editor by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    // The choice of who answers, above, offers "free only" once a free service is ready.
    fun refresh() { profiles = runCatching { registry.list() }.getOrNull(); FreeProviderPolicy.changes.value++ }
    Text(stringResource(R.string.dynamic_provider_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.dynamic_provider_help), style = MaterialTheme.typography.bodySmall)
    if (profiles == null) Text(stringResource(R.string.dynamic_provider_storage_error))
    TextButton(enabled = profiles != null, modifier = Modifier.testTag("dynamic-add").why(WhyNot.first((profiles == null) to WhyNot.LOADING)), onClick = {
        selected = null; editor = true
    }) { Text(stringResource(R.string.dynamic_provider_add)) }
    profiles.orEmpty().forEach { profile ->
        TextButton(onClick = { selected = profile.id; editor = true }) {
            Text(profile.model.name + " · " + profile.model.model)
        }
        Text(stringResource(dynamicBilling(profile.billing)) + " · " +
            stringResource(dynamicState(profile)), style = MaterialTheme.typography.bodySmall)
        dynamicProviderHealthText(profile)
    }
    if (editor) dynamicProviderEditor(registry, selected, changed = ::refresh) {
        editor = false; refresh()
    }
}

@Composable
internal fun dynamicProviderHealthText(profile: DynamicProviderRegistry.Profile) {
    val h = profile.health
    val context = LocalContext.current.applicationContext
    val status = SpendMeter.Store(context).status(DynamicProviderRuntime.account(profile))
    Text(stringResource(R.string.dynamic_provider_spend, SpendMeter.usd(status.day), SpendMeter.usd(status.month)),
        style = MaterialTheme.typography.bodySmall)
    if (status.unknownToday || status.unknownMonth) Text(stringResource(R.string.dynamic_provider_spend_unknown))
    Text(stringResource(R.string.dynamic_provider_health, h.estimateMillis.takeIf { it > 0 }?.toString() ?: "—", h
        .failures),
        style = MaterialTheme.typography.bodySmall)
    if (h.quotaRemaining != null && h.quotaLimit != null) {
        val checked = Formats.formatter("MMM d, h:mm a")
            .withZone(java.time.ZoneId.of("Asia/Beirut")).format(java.time.Instant.ofEpochMilli(h.quotaCheckedAtMillis))
        Text(stringResource(R.string.dynamic_provider_quota, h.quotaRemaining, h.quotaLimit, checked),
            style = MaterialTheme.typography.bodySmall)
    }
    if (h.blockedUntilMillis == Long.MAX_VALUE) Text(stringResource(R.string.dynamic_provider_suspended))
    else if (h.blockedUntilMillis > System.currentTimeMillis()) {
        val formatter = Formats.formatter("MMM d, h:mm a")
            .withZone(java.time.ZoneId.of("Asia/Beirut"))
        Text(stringResource(R.string.dynamic_provider_retry_at,
            formatter.format(java.time.Instant.ofEpochMilli(h.blockedUntilMillis))), style = MaterialTheme.typography
                .bodySmall)
    }
}

internal fun dynamicBilling(billing: DynamicProviderRegistry.Billing): Int = when (billing) {
    DynamicProviderRegistry.Billing.FREE -> R.string.dynamic_provider_free
    DynamicProviderRegistry.Billing.PAID -> R.string.dynamic_provider_paid
    DynamicProviderRegistry.Billing.MIXED -> R.string.dynamic_provider_mixed
    DynamicProviderRegistry.Billing.UNKNOWN -> R.string.dynamic_provider_unknown
}

internal fun dynamicState(profile: DynamicProviderRegistry.Profile): Int = when {
    !profile.enabled -> R.string.dynamic_provider_disabled
    profile.eligible -> R.string.dynamic_provider_ready
    else -> R.string.dynamic_provider_unqualified
}

@Composable
internal fun dynamicToggle(value: Boolean, whyNot: String?, label: Int, tag: String, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Switch(value, change, modifier = Modifier.testTag("dynamic-$tag").named(stringResource(label)).why(whyNot),
            enabled = whyNot == null)
    }
}
