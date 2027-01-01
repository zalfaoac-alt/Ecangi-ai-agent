package org.ecangi.agent.cleanv2.components

import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.ecangi.agent.R

internal fun photoWorkspaceCanOpen(approvalDialogOpen: Boolean, pickerPending: Boolean): Boolean =
    !approvalDialogOpen && !pickerPending

internal tailrec fun Context.componentActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> if (baseContext === this) null else baseContext.componentActivity()
    else -> null
}

private val photoSurface get() = EaglePalette.Background
private val photoCard get() = EaglePalette.Panel
private val photoText get() = EaglePalette.Ink
private val photoAction get() = EaglePalette.Cyan
private val photoOutline get() = EaglePalette.Outline

/** A separate, read-only workspace for exactly the photos the owner chooses from the platform picker. */
@Composable
internal fun PhotoWorkspacePanel(
    modifier: Modifier = Modifier,
    approvalDialogOpen: Boolean = false,
    asTile: Boolean = false,
    entryTag: String = "eagle-photo-workspace",
) {
    val context = LocalContext.current
    val activity = remember(context) { context.componentActivity() }
    var open by remember { mutableStateOf(false) }
    var pickerPending by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var message by remember { mutableStateOf<Int?>(null) }
    val approvalOpen by rememberUpdatedState(approvalDialogOpen)

    fun clear() {
        selection = emptyList()
        message = null
    }
    fun close() {
        open = false
        clear()
    }
    val contract = remember { ActivityResultContracts.PickMultipleVisualMedia(PHOTO_PREVIEW_MAX_ITEMS) }
    val launcher = rememberLauncherForActivityResult(contract) { uris ->
        pickerPending = false
        if (open && !approvalOpen) {
            selection = boundedPhotoSelection(uris) { it.scheme == ContentResolver.SCHEME_CONTENT }
            message = when {
                uris.isEmpty() -> R.string.photo_workspace_cancelled
                selection.isEmpty() -> R.string.photo_workspace_no_usable_selection
                else -> null
            }
        }
    }

    LaunchedEffect(approvalDialogOpen) { if (approvalDialogOpen) close() }
    DisposableEffect(activity) {
        // A launched picker may stop Eagle before returning. Drop previews on any stop; stay open
        // only while waiting for a picker result. No selection is ever put in saved instance state.
        val watcher = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                if (!pickerPending) close() else clear()
            }
        }
        activity?.lifecycle?.addObserver(watcher)
        onDispose { activity?.lifecycle?.removeObserver(watcher) }
    }

    val tag = modifier.testTag(entryTag)
    val enabled = photoWorkspaceCanOpen(approvalDialogOpen, pickerPending)
    if (asTile) EagleActionTile(R.string.eagle_action_photos, TileLook(Icons.Default.Image, EaglePalette.Cyan), tag, enabled) { open = true }
    else TextButton(onClick = { open = true }, enabled = enabled,
        modifier = tag.why(WhyNot.first(approvalDialogOpen to WhyNot.APPROVAL, !enabled to WhyNot.WORKING))) {
        Text(stringResource(R.string.photo_workspace_title))
    }
    if (!open || approvalDialogOpen) return

    AlertDialog(
        onDismissRequest = ::close,
        modifier = Modifier.testTag("eagle-photo-preview-dialog"),
        containerColor = photoSurface,
        title = { Text(stringResource(R.string.photo_workspace_title), color = photoText) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.photo_workspace_read_only), color = photoText)
                Text(stringResource(R.string.photo_workspace_limit, PHOTO_PREVIEW_MAX_ITEMS), color = photoText)
                if (pickerPending) {
                    Text(stringResource(R.string.photo_workspace_waiting), color = photoText)
                }
                message?.let { Text(stringResource(it), color = photoText) }
                if (selection.isNotEmpty()) PhotoPreviews(selection, context.contentResolver)
                if (selection.isNotEmpty() && !pickerPending) {
                    TextButton(onClick = ::clear, modifier = Modifier.testTag("eagle-photo-preview-clear")) {
                        Text(stringResource(R.string.photo_workspace_clear), color = photoAction)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !pickerPending,
                onClick = {
                    clear()
                    pickerPending = true
                    try {
                        launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    } catch (_: android.content.ActivityNotFoundException) {
                        pickerPending = false
                        message = R.string.photo_workspace_picker_unavailable
                    } catch (_: SecurityException) {
                        pickerPending = false
                        message = R.string.photo_workspace_picker_unavailable
                    }
                },
                modifier = Modifier.testTag("eagle-photo-preview-pick").why(WhyNot.working(pickerPending))
            ) {
                Text(stringResource(R.string.photo_workspace_choose), color = photoAction)
            }
        },
        dismissButton = {
            TextButton(onClick = ::close, modifier = Modifier.testTag("eagle-photo-preview-close")) {
                Text(stringResource(R.string.photo_workspace_close), color = photoAction)
            }
        }
    )
}

@Composable
private fun PhotoPreviews(selection: List<Uri>, resolver: ContentResolver) {
    val results = remember(selection) { mutableStateListOf<PhotoPreview>() }
    LaunchedEffect(selection, resolver) {
        for (uri in selection) results.add(PhotoPreviewLoader.load(resolver, uri))
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 85.dp),
        modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).testTag("eagle-photo-preview-grid"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items(selection.indices.toList(), key = { it }) { index ->
            val result = results.getOrNull(index)
            Card(
                modifier = Modifier.aspectRatio(1f),
                colors = CardDefaults.cardColors(containerColor = photoCard, contentColor = photoText),
                border = BorderStroke(1.dp, photoOutline)
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (result is PhotoPreview.Ready) {
                        Image(
                            bitmap = result.image.asImageBitmap(),
                            contentDescription = stringResource(R.string.photo_workspace_selected_image, index + 1),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().testTag("eagle-photo-preview-ready")
                        )
                    } else {
                        val label = when (result) {
                            PhotoPreview.Unavailable.NOT_SUPPORTED -> R.string.photo_workspace_not_supported
                            PhotoPreview.Unavailable.NOT_ALLOWED -> R.string.photo_workspace_access_unavailable
                            PhotoPreview.Unavailable.UNREADABLE -> R.string.photo_workspace_unreadable
                            PhotoPreview.Unavailable.TIMEOUT -> R.string.photo_workspace_timeout
                            else -> R.string.photo_workspace_loading
                        }
                        Text(stringResource(label), Modifier.padding(6.dp),
                            style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
