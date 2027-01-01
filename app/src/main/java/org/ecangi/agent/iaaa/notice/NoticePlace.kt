package org.ecangi.agent.iaaa.notice

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.predictive.PredictiveNotification

/** Where a tap leads: the very thing the notice speaks of, not just Eagle (NTF-07). */
internal enum class NoticePlace {
    CHAT, REMINDER, TASK, BACKGROUND, PROMISES, PREDICTIVE, RADAR, MORNING, OVERNIGHT, BACKUP, LIBRARY, WATCH, FORECAST
}

/**
 * A tapped notice waits here until the chat screen is unlocked and can show its place. Another app that sends the same
 * extras only opens one of Eagle's own screens: nothing is decided, sent or changed by an intent.
 */
internal object NoticeOpen {
    data class Target(val place: NoticePlace, val about: String)
    /** The very posting that was tapped. */
    data class Tap(val key: String, val token: String)

    const val PLACE = "eagle_notice_place"
    const val ABOUT = "eagle_notice_about"
    const val KEY = "eagle_notice_key"
    const val TOKEN = "eagle_notice_token"
    private const val MOST = 80
    private val asked = MutableStateFlow<Target?>(null)
    val target: StateFlow<Target?> = asked

    fun intent(context: Context, tap: Tap, place: NoticePlace, about: String): Intent =
        Intent(context, CleanChatActivity::class.java).putExtra(KEY, tap.key).putExtra(TOKEN, tap.token)
            .putExtra(PLACE, place.name).putExtra(ABOUT, about).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
                // The predictive review has its own door, guarded by its own switch.
                if (place == NoticePlace.PREDICTIVE) setAction(PredictiveNotification.REVIEW_ACTION)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }

    /** Pure: where these extras lead, or null for none and for anything unknown. */
    fun read(place: String?, about: String?): Target? {
        val known = NoticePlace.entries.firstOrNull { it.name == place } ?: return null
        return Target(known, about.orEmpty().take(MOST))
            .takeIf { known != NoticePlace.CHAT && known != NoticePlace.PREDICTIVE }
    }

    /**
     * The opened notice, so that it is not said again; null when no notice was tapped. Eagle opened in any
     * other way lets an older tap go: its place must not come up by itself later.
     */
    fun accept(intent: Intent?): Tap? {
        asked.value = read(intent?.getStringExtra(PLACE), intent?.getStringExtra(ABOUT))
        return intent?.getStringExtra(KEY)?.let { Tap(it, intent.getStringExtra(TOKEN).orEmpty()) }
    }

    fun ask(target: Target) { asked.value = target }
    fun taken() { asked.value = null }

    private val behindLock = MutableStateFlow(false)
    /** The background tasks have their panel in the chat screen: told only once the screen is unlocked. */
    val background: StateFlow<Boolean> = behindLock
    fun showBackground(show: Boolean) { behindLock.value = show }
}
