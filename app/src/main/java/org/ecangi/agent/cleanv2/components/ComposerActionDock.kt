package org.ecangi.agent.cleanv2.components

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.ecangi.agent.R

internal data class ComposerDockActions(
    val outputMuted: Boolean, val mute: () -> Unit, val approvalOpen: Boolean,
    val taskCount: Int, val tasks: () -> Unit
)

internal data class ComposerDockAvailability(
    val mayEdit: Boolean, val mayToggleVoice: Boolean, val mayOpenTasks: Boolean
)

internal fun composerDockAvailability(
    busy: Boolean, approvalOpen: Boolean, talking: Boolean
): ComposerDockAvailability {
    val mayStart = !busy && !approvalOpen
    return ComposerDockAvailability(
        mayEdit = mayStart, mayToggleVoice = talking || mayStart, mayOpenTasks = !approvalOpen
    )
}

/** Projects existing composer callbacks; it does not own approvals, the microphone, or task execution. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ComposerActionDock(
    actions: ComposerDockActions, busy: Boolean, talking: Boolean,
    onTalk: () -> Unit, onAttach: () -> Unit, onWrite: () -> Unit
) {
    val availability = composerDockAvailability(busy, actions.approvalOpen, talking)
    val shape = RoundedCornerShape(20.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("eagle-composer-dock")
        .background(Brush.verticalGradient(listOf(EaglePalette.Raised, EaglePalette.Panel)), shape)
        .border(1.dp, EaglePalette.Outline, shape).padding(4.dp)) {
        // Equal dp widths can each round up and wrap the fifth action despite ample room.
        // Use the actual measured pixels on wide landscape layouts; narrow layouts still wrap.
        val canFitLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE &&
            maxWidth >= 280.dp
        val width = if (canFitLandscape) with(LocalDensity.current) { (constraints.maxWidth / 5).toDp() }
            else (maxWidth / 5).coerceAtLeast(56.dp)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
            verticalArrangement = Arrangement.Center) {
            DockMuteAction(width, actions.outputMuted, actions.mute)
            DockAction(width, "write", Icons.Default.Keyboard, stringResource(R.string.eagle_dock_write),
                enabled = availability.mayEdit, onClick = onWrite)
            DockAction(width, "mic", if (talking) Icons.Default.Stop else Icons.Default.Mic,
                stringResource(R.string.eagle_dock_voice),
                stringResource(if (talking) R.string.eagle_visual_end_voice else R.string.eagle_visual_start_voice),
                enabled = availability.mayToggleVoice, glow = true, onClick = onTalk)
            DockAction(width, "files", Icons.Default.AttachFile, stringResource(R.string.eagle_dock_files),
                stringResource(R.string.eagle_chat_attach), enabled = availability.mayEdit, onClick = onAttach)
            DockAction(width, "tasks", Icons.Default.ListAlt, stringResource(R.string.eagle_dock_tasks),
                stringResource(R.string.eagle_chat_background_count, actions.taskCount),
                enabled = availability.mayOpenTasks, onClick = actions.tasks)
        }
    }
}

/** The visible dock control exposes the same checked state as the shared speech output. */
@Composable
private fun DockMuteAction(width: androidx.compose.ui.unit.Dp, muted: Boolean, onToggle: () -> Unit) {
    Box(
        Modifier.width(width).heightIn(min = 48.dp).testTag("eagle-dock-mute")
            .toggleable(value = muted, role = Role.Switch, onValueChange = { onToggle() })
            .padding(horizontal = 1.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        DockActionContent(
            if (muted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
            stringResource(if (muted) R.string.eagle_dock_unmute else R.string.eagle_dock_mute),
            stringResource(voiceOutputMuteActionLabel(muted)), enabled = true, glow = false
        )
    }
}

@Composable
private fun DockAction(
    width: androidx.compose.ui.unit.Dp, tag: String, icon: ImageVector, label: String,
    description: String? = null, enabled: Boolean = true, glow: Boolean = false, onClick: () -> Unit
) {
    TextButton(onClick = onClick, enabled = enabled,
        modifier = Modifier.width(width).heightIn(min = 48.dp).testTag("eagle-dock-$tag"),
        contentPadding = PaddingValues(horizontal = 1.dp, vertical = 5.dp)) {
        DockActionContent(icon, label, description, enabled, glow)
    }
}

@Composable
private fun DockActionContent(
    icon: ImageVector, label: String, description: String?, enabled: Boolean, glow: Boolean
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val rim = if (glow) Modifier.border(1.5.dp,
            Brush.linearGradient(listOf(EaglePalette.Cyan, EaglePalette.Violet)), CircleShape) else Modifier
        Box(rim.size(30.dp), contentAlignment = Alignment.Center) {
            Icon(icon, description, Modifier.size(18.dp),
                tint = (if (glow) EaglePalette.Cyan else EaglePalette.Ink).copy(alpha = if (enabled) 1f else .38f))
        }
        Text(label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center,
            color = EaglePalette.Subtle.copy(alpha = if (enabled) 1f else .38f))
    }
}
