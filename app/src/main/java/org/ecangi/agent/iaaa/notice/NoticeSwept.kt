package org.ecangi.agent.iaaa.notice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** He swept a notice away: it is not said again. Not exported; it can only close a record. */
class NoticeSwept : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra(NoticeOpen.KEY) ?: return
        Notices.closed(context, NoticeOpen.Tap(key, intent.getStringExtra(NoticeOpen.TOKEN).orEmpty()),
            NoticeState.DISMISSED)
    }

    internal companion object {
        fun intent(context: Context, tap: NoticeOpen.Tap): Intent =
            Intent(context, NoticeSwept::class.java).putExtra(NoticeOpen.KEY, tap.key)
                .putExtra(NoticeOpen.TOKEN, tap.token)
    }
}
