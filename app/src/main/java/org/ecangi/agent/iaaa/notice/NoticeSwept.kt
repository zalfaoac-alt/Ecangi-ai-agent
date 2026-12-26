package org.ecangi.agent.iaaa.notice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** He swept a notice away: it is not said again. Not exported; it can only close a record. */
class NoticeSwept : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra(NoticeOpen.KEY) ?: return
        Notices.closed(context, key, NoticeState.DISMISSED)
    }

    internal companion object {
        fun intent(context: Context, key: String): Intent =
            Intent(context, NoticeSwept::class.java).putExtra(NoticeOpen.KEY, key)
    }
}
