package org.ecangi.agent.cleanv2.components

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.ecangi.agent.iaaa.provider.FreeProviderPolicy
import org.ecangi.agent.iaaa.provider.FreeProviderProfiles
import org.ecangi.agent.iaaa.provider.FreeProviderSlot
import org.ecangi.agent.iaaa.provider.ProviderMode
import org.ecangi.agent.iaaa.provider.hasEligibleForSettings

private fun freeReady(context: Context): Boolean = runCatching {
    val profiles = FreeProviderProfiles(context)
    FreeProviderSlot.entries.any { profiles.read(it)?.eligibleForPrivateContext == true } ||
        DynamicProviderRegistry(context).hasEligibleForSettings()
}.getOrDefault(false)

/** The button in the chat: who answers from the next message on. */
@Composable
internal fun providerModeButton(enabled: Boolean) {
    val context = LocalContext.current.applicationContext
    val policy = remember(context) { FreeProviderPolicy(context) }
    val changes by FreeProviderPolicy.changes.collectAsState()
    val mode = remember(changes) { policy.mode }
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.testTag("provider-mode")) {
            Text(stringResource(ModeText.of(mode)?.label ?: R.string.provider_mode_title), maxLines = 1,
                style = MaterialTheme.typography.labelMedium)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (open) providerModeChoices(policy, mode) { open = false }
        }
    }
}

/** The same three choices, in the menu and in the settings. */
@Composable
internal fun providerModeChoices(policy: FreeProviderPolicy, mode: ProviderMode, services: Any? = null,
                                 chosen: () -> Unit = {}) {
    val context = LocalContext.current.applicationContext
    val ready = remember(mode, services) { freeReady(context) }
    var failed by remember { mutableStateOf(false) }
    ModeText.entries.forEach { one ->
        val selectable = one.selectable(ready)
        DropdownMenuItem(enabled = selectable || one.mode == mode, modifier = Modifier.testTag("mode-" + one.name),
            leadingIcon = { RadioButton(selected = one.mode == mode, onClick = null) },
            text = { Column(Modifier.widthIn(max = 280.dp)) {
                Text(stringResource(one.label))
                Text(stringResource(if (selectable) one.help else R.string.provider_mode_free_missing),
                    style = MaterialTheme.typography.bodySmall)
            } },
            onClick = {
                failed = runCatching { policy.choose(one.mode) }.isFailure
                if (!failed) chosen()
            })
    }
    if (failed) Text(stringResource(R.string.free_first_save_error))
}
