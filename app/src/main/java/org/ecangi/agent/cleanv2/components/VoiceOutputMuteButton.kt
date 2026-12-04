package org.ecangi.agent.cleanv2.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import org.ecangi.agent.R

internal fun voiceOutputMuteActionLabel(muted: Boolean): Int =
    if (muted) R.string.eagle_unmute_output else R.string.eagle_mute_output

/** Controls spoken output only; the microphone and task controls remain independent. */
@Composable
internal fun VoiceOutputMuteButton(muted: Boolean, onToggle: () -> Unit) {
    IconToggleButton(checked = muted, onCheckedChange = { onToggle() },
        modifier = Modifier.testTag("eagle-output-mute")) {
        Icon(if (muted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
            contentDescription = stringResource(voiceOutputMuteActionLabel(muted)))
    }
}
