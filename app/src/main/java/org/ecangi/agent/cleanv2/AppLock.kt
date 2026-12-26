package org.ecangi.agent.cleanv2

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context

/**
 * Optional lock: when the owner turns it on, Eagle asks for the phone's own fingerprint / PIN when it opens or
 * comes back after a minute away. No library: Android's keyguard confirmation. Off by default.
 */
object AppLock {
    private const val PREFS = "eagle_lock"
    private const val KEY = "enabled"
    const val GRACE_MS = 60_000L
    /** When Eagle last went to the background, for the whole app (turning the phone or split screen keeps it). */
    @Volatile var awaySince: Long? = null

    fun enabled(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
    fun setEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
    }

    /** Pure: lock now? Only when on, the phone has a lock, and Eagle was away longer than the grace time (or just opened). */
    fun shouldLock(on: Boolean, phoneSecure: Boolean, awaySince: Long?, now: Long): Boolean =
        on && phoneSecure && (awaySince == null || awaySince == PROMPTING ||
            // After an unlock the mark lies up to one grace time ahead; further ahead, the date was moved back.
            now - awaySince !in -GRACE_MS until GRACE_MS)

    /** The unlock prompt is open: rotating meanwhile does not open a second one (see [CleanChatActivity]). */
    const val PROMPTING = Long.MAX_VALUE / 2

    @Suppress("DEPRECATION")
    fun intent(activity: Activity) = activity.getSystemService(KeyguardManager::class.java)
        ?.takeIf { it.isDeviceSecure }
        ?.createConfirmDeviceCredentialIntent("Eagle", tr("افتح إيجل"))

    fun phoneSecure(context: Context): Boolean = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
}
