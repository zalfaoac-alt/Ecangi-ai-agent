package org.ecangi.agent.e2e

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry

/** What was copied on this phone. Android 8 hands its clipboard out only on the main thread. */
internal fun phoneClipboard(context: Context): ClipboardManager {
    var found: ClipboardManager? = null
    InstrumentationRegistry.getInstrumentation().runOnMainSync { found = context.getSystemService(ClipboardManager::class.java) }
    return checkNotNull(found) { "this phone has no clipboard" }
}

/** Nothing is left from before. Android 8 cannot clear it, but it can hold empty words. */
internal fun ClipboardManager.emptied() =
    if (Build.VERSION.SDK_INT >= 28) clearPrimaryClip() else setPrimaryClip(ClipData.newPlainText("", ""))
