package org.ecangi.agent.cleanv2.components

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import org.ecangi.agent.cleanv2.tr

/**
 * UI-12: a control that cannot be used now says why, in one short sentence: when he touches it, and to a screen reader
 * without touching. The sentence tells him what to do, not how Eagle is built.
 */
internal object WhyNot {
    val WORKING get() = tr("انتظر حتى ينتهي العمل الجاري.")
    val ANSWERING get() = tr("انتظر حتى يكتمل الرد، أو أوقفه أولاً.")
    val APPROVAL get() = tr("أجب أولاً عن بطاقة الموافقة.")
    val LOADING get() = tr("انتظر حتى يكتمل التحميل.")

    /** The first reason that holds, or null when the control can be used. */
    fun first(vararg reasons: Pair<Boolean, String>): String? = reasons.firstOrNull { it.first }?.second

    fun working(now: Boolean): String? = first(now to WORKING)
    fun answering(now: Boolean): String? = first(now to ANSWERING)
    fun approval(open: Boolean): String? = first(open to APPROVAL)

    private var last: Toast? = null
    /** The last sentence shown. */
    var said: String? = null
        private set

    fun say(context: Context, reason: String) {
        said = reason
        last?.cancel()   // touching again does not pile up sentences
        last = Toast.makeText(context.applicationContext, reason, Toast.LENGTH_SHORT).also { it.show() }
    }
}

/** Put on the control itself, next to its `enabled`. With no [reason] nothing is added. */
internal fun Modifier.why(reason: String?): Modifier = if (reason == null) this else composed {
    val context = LocalContext.current
    semantics { stateDescription = reason }.pointerInput(reason) {
        awaitEachGesture {
            // A disabled control swallows the touch, so it is seen on its way in. A scroll is not a touch.
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (waitForUpOrCancellation(PointerEventPass.Initial) != null) WhyNot.say(context, reason)
        }
    }
}
