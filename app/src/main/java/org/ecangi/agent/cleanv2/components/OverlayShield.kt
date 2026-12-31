package org.ecangi.agent.cleanv2.components

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import android.view.MotionEvent
import android.view.Window

/**
 * While Eagle asks "do it?", no other app may lie over the question: a window that hides or repaints the words would
 * take his touch as a yes to something he did not read. Android 12 and later takes such windows away while the
 * question is open; on Android 11, or if that is refused, a touch does not count while another window covers any part
 * of the question.
 */
internal object OverlayShield {
    enum class Way { HIDDEN, TOUCH_IGNORED }

    fun put(api: Int, hideOthers: () -> Unit, ignoreCoveredTouch: () -> Unit): Way {
        if (api >= Build.VERSION_CODES.S && runCatching(hideOthers).isSuccess) return Way.HIDDEN
        ignoreCoveredTouch()
        return Way.TOUCH_IGNORED
    }
}

/** Android's own filter lets a touch through when the other window covers only the words beside the button. */
internal class UncoveredTouch(private val own: Window.Callback) : Window.Callback by own {
    override fun dispatchTouchEvent(event: MotionEvent): Boolean = covered(event.flags) || own.dispatchTouchEvent(event)

    companion object {
        fun covered(flags: Int) =
            flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0
    }
}

/** Placed inside a dialog: protects that dialog's own window for as long as it is open. */
@Composable
internal fun ShieldThisQuestion() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = generateSequence(view.parent) { it.parent }.plus(view)
            .filterIsInstance<DialogWindowProvider>().firstOrNull()?.window
        if (window != null) OverlayShield.put(Build.VERSION.SDK_INT,
            hideOthers = { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) window.setHideOverlayWindows(true) },
            ignoreCoveredTouch = {
                window.decorView.filterTouchesWhenObscured = true
                window.callback = UncoveredTouch(window.callback)
            })
        onDispose { }
    }
}
