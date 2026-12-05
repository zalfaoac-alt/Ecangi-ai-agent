package org.ecangi.agent.cleanv2.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import org.ecangi.agent.R
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class ApprovedPortrait(val asset: String, val display: String) {
    MISHKA("approved-appearance/mishka.webp", "Mishka"),
    LEO("approved-appearance/leo.webp", "Leo");

    fun next() = if (this == MISHKA) LEO else MISHKA
}

internal fun safePortraitBounds(width: Int, height: Int): Boolean =
    width in 1..512 && height in 1..640

private fun loadPortrait(context: Context, portrait: ApprovedPortrait): Bitmap? = runCatching {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.assets.open(portrait.asset).use { BitmapFactory.decodeStream(it, null, options) }
    if (!safePortraitBounds(options.outWidth, options.outHeight)) return null
    context.assets.open(portrait.asset).use { BitmapFactory.decodeStream(it) }
}.getOrNull()

@Composable
internal fun ApprovedAvatarPortrait(modifier: Modifier = Modifier, listening: Boolean = false, playing: Boolean = false,
    portraitSize: Dp = 98.dp, canSwitch: Boolean = true) {
    val context = LocalContext.current.applicationContext
    val prefs = remember(context) { context.getSharedPreferences("eagle_approved_avatar_ui", Context.MODE_PRIVATE) }
    var selected by remember(context) {
        mutableStateOf(ApprovedPortrait.entries.firstOrNull { it.name == prefs.getString("selected", null) } ?: ApprovedPortrait.MISHKA)
    }
    var avatars by remember(context) { mutableStateOf(emptyMap<ApprovedPortrait, Bitmap>()) }
    LaunchedEffect(context) {
        avatars = withContext(Dispatchers.IO) {
            ApprovedPortrait.entries.mapNotNull { choice -> loadPortrait(context, choice)?.let { choice to it } }.toMap()
        }
    }
    val asset = avatars[selected] ?: return  // no unrelated or stock art is substituted on public builds
    val tilt by animateFloatAsState(if (listening && !playing) -3f else 0f, label = "real-listening-pose")
    val speakingLabel = stringResource(R.string.eagle_visual_speaking)
    val playbackCue = if (playing) Modifier.border(2.dp, EaglePalette.Cyan, RoundedCornerShape(12.dp))
        .semantics { stateDescription = speakingLabel } else Modifier
    Column(modifier.testTag("eagle-approved-avatar"), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(asset.asImageBitmap(), selected.display, modifier = Modifier.size(portraitSize).then(playbackCue).graphicsLayer { rotationZ = tilt },
            contentScale = ContentScale.Fit)
        if (canSwitch && avatars.containsKey(selected.next())) TextButton(onClick = {
            selected = selected.next()
            prefs.edit().putString("selected", selected.name).apply()
        }) { Text(selected.display, color = EaglePalette.Subtle) }
    }
}
