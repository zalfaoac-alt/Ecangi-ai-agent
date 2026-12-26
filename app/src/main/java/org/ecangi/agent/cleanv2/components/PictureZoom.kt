package org.ecangi.agent.cleanv2.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.tr

/** Pure limits of the zoom: from the whole picture to five times, never dragged off the screen. */
internal object PictureZoom {
    const val WHOLE = 1f
    const val CLOSE_UP = 2.5f
    private const val MAX = 5f
    private const val STEP = 1.6f
    private const val HALF = 0.5f

    fun scale(now: Float, change: Float): Float = (now * change).coerceIn(WHOLE, MAX)

    fun shift(wanted: Offset, scale: Float, width: Int, height: Int): Offset {
        val sideways = width * (scale - WHOLE) / 2f
        val upright = height * (scale - WHOLE) / 2f
        return Offset(wanted.x.coerceIn(0f - sideways, sideways), wanted.y.coerceIn(0f - upright, upright))
    }

    /** ACC-08: the same without fingers on the picture: closer, farther, and to each side while it is larger than the screen. */
    fun actions(scale: Float, shift: Offset, change: (Float, Offset, Int, Int) -> Unit): List<Pair<String, (Int, Int) -> Unit>> {
        fun zoom(name: String, by: Float) = name to { w: Int, h: Int -> scale(scale, by).let { change(it, shift, w, h) } }
        fun move(name: String, x: Float, y: Float) = name to { w: Int, h: Int -> change(scale, shift + Offset(w * x, h * y), w, h) }
        val larger = scale > WHOLE
        return listOfNotNull(zoom(tr("تكبير الصورة"), STEP).takeIf { scale < MAX }, zoom(tr("تصغير الصورة"), 1 / STEP).takeIf { larger }) +
            if (!larger) emptyList() else listOf(move(tr("إلى اليمين"), -HALF, 0f), move(tr("إلى اليسار"), HALF, 0f),
                move(tr("إلى الأعلى"), 0f, HALF), move(tr("إلى الأسفل"), 0f, -HALF))
    }

    /** Two taps: closer where he is, or back to the whole picture. */
    fun afterDoubleTap(now: Float): Float = if (now > WHOLE) WHOLE else CLOSE_UP
}

/**
 * A picture on the whole screen: two fingers or two taps bring it closer, one finger moves it, ✕ or one tap closes.
 * Without [onClose] it is a page inside another screen.
 */
@Composable
internal fun zoomablePicture(picture: Bitmap?, label: String = tr("الصورة المرفقة"), onClose: (() -> Unit)? = null) {
    var scale by remember(picture) { mutableFloatStateOf(PictureZoom.WHOLE) }
    var shift by remember(picture) { mutableStateOf(Offset.Zero) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    val shown = tr("التكبير %s×", String.format(java.util.Locale.ROOT, "%.1f", scale))
    val behind = if (onClose == null) Color.Transparent else Color.Black
    Box(Modifier.fillMaxSize().background(behind).testTag("eagle-picture")
        .semantics {
            stateDescription = shown
            customActions = PictureZoom.actions(scale, shift) { closer, moved, width, height ->
                scale = closer; shift = PictureZoom.shift(moved, closer, width, height) }.map { (name, act) ->
                CustomAccessibilityAction(name) { act(area.width, area.height); true } }
        }.onSizeChanged { area = it }
        .clipToBounds().pointerInput(picture) {
            detectTransformGestures { _, pan, zoom, _ ->
                scale = PictureZoom.scale(scale, zoom)
                shift = PictureZoom.shift(shift + pan, scale, size.width, size.height)
            }
        }
        .pointerInput(picture) {
            detectTapGestures(onDoubleTap = {
                scale = PictureZoom.afterDoubleTap(scale); shift = Offset.Zero
            }, onTap = { if (scale == PictureZoom.WHOLE) onClose?.invoke() })
        }, contentAlignment = Alignment.Center) {
        picture?.let {
            Image(it.asImageBitmap(), contentDescription = label, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale; scaleY = scale; translationX = shift.x; translationY = shift.y
                })
        }
        if (onClose != null) IconButton(onClick = onClose, Modifier.align(Alignment.TopEnd).padding(12.dp)) {
            Icon(Icons.Default.Close, tr("إغلاق"), tint = Color.White)
        }
    }
}
