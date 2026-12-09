package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import org.ecangi.agent.R

internal fun showVoiceInput(input: String): Boolean = input.isBlank()
internal fun showBackgroundTaskButton(input: String, busy: Boolean) = !busy && input.isNotBlank()

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ChatInputBar(
    input: String,
    onInputChange: (String) -> Unit,
    busy: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onAttach: () -> Unit,
    onVoice: () -> Unit,
    onBackgroundTask: (() -> Unit)? = null,
    listening: Boolean = false,
    attachment: String? = null,
    onRemoveAttachment: () -> Unit = {},
    onTalk: (() -> Unit)? = null,
    talking: Boolean = false,
    dock: ComposerDockActions? = null
) {
    val editorFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // Diagnostic branch only. Identify synthetic fixtures without logging draft text.
    val view = LocalView.current
    val field = remember { Any() }
    val currentText = rememberUpdatedState(input)
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    fun trace(event: String, value: String = currentText.value) {
        val label = when (value) {
            "" -> "empty"
            "Unsent ordinary fixture" -> "ordinary-fixture"
            "Unsent private fixture" -> "private-fixture"
            else -> "other"
        }
        android.util.Log.i("EagleDraftEditor",
            "$event field=${System.identityHashCode(field)} root=${System.identityHashCode(view)} value=$label length=${value.length}")
    }
    DisposableEffect(view, field) {
        val lifecycle = view.findViewTreeLifecycleOwner()?.lifecycle
        val observer = LifecycleEventObserver { _, event -> trace("lifecycle:$event") }
        val windowObserver = android.view.ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            trace("windowFocus:$focused")
        }
        val tree = view.viewTreeObserver
        tree.addOnWindowFocusChangeListener(windowObserver)
        trace("mount lifecycle=${lifecycle?.currentState}")
        lifecycle?.addObserver(observer)
        onDispose {
            trace("dispose lifecycle=${lifecycle?.currentState}")
            lifecycle?.removeObserver(observer)
            if (tree.isAlive) tree.removeOnWindowFocusChangeListener(windowObserver)
            else if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(windowObserver)
        }
    }
    LaunchedEffect(input) { trace("render", input) }
    LaunchedEffect(imeInsets, density, view) {
        snapshotFlow { imeInsets.getBottom(density) > 0 }.collect { visible -> trace("imeVisible:$visible") }
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(8.dp).navigationBarsPadding().imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        attachment?.let { Box(Modifier.fillMaxWidth().padding(start = 48.dp, bottom = 6.dp)) { AttachmentThumb(it, 64, onRemoveAttachment) } }
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            if (dock == null) IconButton(
                onClick = onAttach,
                enabled = !busy,
                modifier = Modifier.padding(bottom = 4.dp),
                colors = IconButtonDefaults.iconButtonColors(
                    contentColor = EaglePalette.Subtle, disabledContentColor = EaglePalette.Subtle.copy(alpha = .38f)
                )
            ) { Icon(Icons.Default.AttachFile, contentDescription = stringResource(R.string.eagle_chat_attach)) }

            OutlinedTextField(
                value = input,
                onValueChange = { next -> trace("editorCallback", next); onInputChange(next) },
                modifier = Modifier.weight(1f).focusRequester(editorFocus).onFocusChanged { trace("editorFocus:${it.isFocused}") },
                placeholder = { Text(stringResource(R.string.eagle_chat_hint)) },
                // What you type follows its own language: Arabic from the right, other languages from the left.
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                maxLines = 5,
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.outline,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface
                )
            )
            Spacer(Modifier.width(8.dp))
            if (busy) {
                IconButton(onClick = onStop, modifier = Modifier.padding(bottom = 4.dp)) {
                    Icon(Icons.Default.Stop, contentDescription = stringResource(R.string.eagle_chat_stop))
                }
            } else if (showVoiceInput(input) && !listening && attachment == null) {
                // 🗣 voice conversation: speak, Eagle answers aloud and listens again (tap again to end).
                if (dock == null && onTalk != null) IconButton(onClick = onTalk, modifier = Modifier.padding(bottom = 4.dp)) {
                    Text("🗣", color = if (talking) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(
                    onClick = onVoice,
                    enabled = !busy,
                    modifier = Modifier.padding(bottom = 4.dp)
                ) {
                    Icon(Icons.Default.Mic, contentDescription = stringResource(R.string.eagle_chat_dictate),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                // While dictating: the red microphone stops listening; nothing is sent until the owner presses Send.
                if (listening) IconButton(onClick = onVoice, modifier = Modifier.padding(bottom = 4.dp)) {
                    Icon(Icons.Default.Mic, contentDescription = stringResource(R.string.eagle_chat_stop_listening), tint = MaterialTheme.colorScheme.error)
                }
                if (input.isNotBlank() || attachment != null) IconButton(
                    onClick = onSend,
                    enabled = !busy,
                    modifier = Modifier.padding(bottom = 4.dp),
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = MaterialTheme.colorScheme.onSurface,
                        contentColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    if (busy) CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        strokeWidth = 2.dp
                    )
                    else Icon(Icons.Default.ArrowUpward, contentDescription = stringResource(R.string.eagle_chat_send))
                }
            }
        }
        if (onBackgroundTask != null && showBackgroundTaskButton(input, busy)) TextButton(onClick = onBackgroundTask) {
            Text(stringResource(R.string.eagle_chat_background_create))
        }
        if (dock != null && onTalk != null) ComposerActionDock(
            dock, busy = busy, talking = talking, onTalk = onTalk, onAttach = onAttach,
            onWrite = { editorFocus.requestFocus(); keyboard?.show() }
        )
        Text(
            stringResource(R.string.eagle_chat_verify_notice),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
            textAlign = TextAlign.Center
        )
    }
}
