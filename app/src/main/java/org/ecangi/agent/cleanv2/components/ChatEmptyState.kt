package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WorkOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.TaskMachine.State

internal const val EMPTY_STATE_PROMPT = "What can I help with?"

// At 344dp of content, four equal tiles with 8dp gaps still have 80dp each.
internal fun homeTileColumnCount(contentWidthDp: Float, fontScale: Float): Int =
    if (contentWidthDp >= 344f && fontScale <= 1.15f) 4
    else if (contentWidthDp >= 184f && fontScale <= 1.55f) 2 else 1

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatEmptyState(
    onTalk: () -> Unit, onDraft: (String) -> Unit, listening: Boolean, talking: Boolean,
    approvalOpen: Boolean, playing: Boolean, showSavedTasks: Boolean, photo: @Composable (Modifier) -> Unit
) {
    var tasksOpen by androidx.compose.runtime.remember(approvalOpen) { androidx.compose.runtime.mutableStateOf(false) }
    if (tasksOpen && !approvalOpen) LongTasksDialog { tasksOpen = false }
    val search = stringResource(R.string.eagle_draft_search)
    val jobs = stringResource(R.string.eagle_draft_jobs)
    val quiz = stringResource(R.string.eagle_draft_quiz)
    Column(Modifier.fillMaxSize().testTag("eagle-command-home").verticalScroll(rememberScrollState())
        .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.eagle_visual_title), style = MaterialTheme.typography.headlineSmall, color = EaglePalette.Ink)
        HomeVoiceClusterLayout(portrait = { modifier ->
            ApprovedAvatarPortrait(modifier, listening = listening, playing = playing)
        }) {
        Box(Modifier.size(100.dp).background(
            Brush.radialGradient(listOf(EaglePalette.Navy, EaglePalette.Panel, EaglePalette.Cyan.copy(alpha = .25f), EaglePalette.Navy)),
            CircleShape), contentAlignment = Alignment.Center) {
            IconButton(onClick = onTalk, enabled = !approvalOpen,
                modifier = Modifier.size(83.dp).testTag("eagle-primary-voice").border(3.dp,
                    Brush.linearGradient(listOf(EaglePalette.Cyan, ColorBlue, EaglePalette.Violet)), CircleShape)
                    .background(EaglePalette.Navy, CircleShape)) {
                Icon(Icons.Default.Mic, contentDescription = stringResource(
                    if (talking) R.string.eagle_visual_end_voice else R.string.eagle_visual_start_voice),
                    tint = EaglePalette.Ink, modifier = Modifier.size(41.dp))
            }
        }
        }
        Text(stringResource(if (playing) R.string.eagle_visual_speaking
            else if (listening) R.string.eagle_visual_listening
            else if (talking) R.string.eagle_visual_voice_active else R.string.eagle_visual_idle),
            color = if (playing || listening) EaglePalette.Cyan else EaglePalette.Subtle,
            style = MaterialTheme.typography.titleMedium)
        val fontScale = LocalDensity.current.fontScale
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = homeTileColumnCount(maxWidth.value, fontScale)
            val tiles: @Composable (Modifier) -> Unit = { tileModifier ->
                photo(tileModifier)
                EagleActionTile(R.string.eagle_action_search, Icons.Default.Search, EaglePalette.Violet,
                    tileModifier, enabled = !approvalOpen) { onDraft(search) }
                EagleActionTile(R.string.eagle_action_jobs, Icons.Default.WorkOutline, EaglePalette.Amber,
                    tileModifier, enabled = !approvalOpen) { onDraft(jobs) }
                EagleActionTile(R.string.eagle_action_quiz, Icons.Default.Checklist, EaglePalette.Cyan,
                    tileModifier, enabled = !approvalOpen) { onDraft(quiz) }
            }
            val actions = Modifier.fillMaxWidth().testTag("eagle-quick-actions")
            if (columns == 1) {
                Column(actions, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    tiles(Modifier.fillMaxWidth())
                }
            } else {
                FlowRow(actions, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = columns) {
                    tiles(Modifier.weight(1f))
                }
            }
        }
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = EaglePalette.Panel,
            border = androidx.compose.foundation.BorderStroke(1.dp, EaglePalette.Outline)) {
            LongTaskStatusButton(enabled = !approvalOpen, showRows = showSavedTasks && !approvalOpen && !tasksOpen,
                onClick = { tasksOpen = true })
        }
    }
}

/** Keep the centered ring clear of the portrait even in narrow or large-text layouts. */
@Composable
internal fun HomeVoiceClusterLayout(portrait: @Composable (Modifier) -> Unit, microphone: @Composable () -> Unit) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (maxWidth >= 320.dp && fontScale <= 1.25f) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                microphone()
                portrait(Modifier.align(Alignment.CenterEnd))
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                microphone()
                portrait(Modifier)
            }
        }
    }
}

private val ColorBlue = androidx.compose.ui.graphics.Color(0xFF498FFF)

@Composable
internal fun EagleActionTile(label: Int, icon: ImageVector, tint: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    OutlinedButton(onClick = onClick, enabled = enabled,
        modifier = modifier.heightIn(min = 67.dp).background(
            Brush.linearGradient(listOf(EaglePalette.Raised, EaglePalette.Panel)), shape),
        shape = shape, border = androidx.compose.foundation.BorderStroke(1.dp, EaglePalette.Outline),
        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 7.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
            Text(stringResource(label), color = EaglePalette.Ink, style = MaterialTheme.typography.labelMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

/** The home screen projects the saved state; it does not launch jobs or infer their success. */
@Composable
internal fun HomeTaskRows(tasks: List<ExecutionStore.Task>, openTasks: () -> Unit) {
    val rows = remember(tasks) {
        tasks.asReversed().distinctBy { it.id }
            .sortedWith(compareBy<ExecutionStore.Task> {
                when (it.state) {
                    State.WAITING_FOR_APPROVAL, State.OUTCOME_UNKNOWN -> 0
                    State.RUNNING, State.VERIFYING -> 1
                    else -> if (it.state.terminal) 3 else 2
                }
            }.thenByDescending { it.updated }).take(3)
    }
    Column(Modifier.fillMaxWidth().testTag("eagle-home-task-list").padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (task in rows) key(task.id) {
            val total = task.steps.size
            val verified = task.steps.count { it.state == ExecutionStore.StepState.DONE && it.verified == true }
            val status = when {
                task.state == State.COMPLETED && (total == 0 || verified != total) ->
                    stringResource(R.string.eagle_home_task_unverified)
                task.state == State.COMPLETED -> stringResource(R.string.eagle_home_task_verified)
                else -> longTaskStateLabel(task.state)
            }
            Surface(onClick = openTasks, shape = RoundedCornerShape(12.dp), color = EaglePalette.Raised,
                modifier = Modifier.fillMaxWidth().testTag("eagle-home-task-row")) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(task.goal, color = EaglePalette.Ink, style = MaterialTheme.typography.titleSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(status, color = EaglePalette.Subtle, style = MaterialTheme.typography.labelMedium)
                    if (total > 0) {
                        Text(stringResource(R.string.eagle_home_task_progress, verified, total),
                            color = EaglePalette.Subtle, style = MaterialTheme.typography.labelSmall)
                        LinearProgressIndicator(progress = { verified.toFloat() / total },
                            modifier = Modifier.fillMaxWidth(), color = EaglePalette.Cyan, trackColor = EaglePalette.Panel)
                    }
                }
            }
        }
    }
}
