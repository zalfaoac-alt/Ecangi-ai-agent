package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.cleanv2.words
import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers, for this app process, which exact write was just dispatched. The owner still decides, but an identical
 * send or reply made minutes earlier is shown in the approval text instead of going out twice unnoticed.
 */
internal object GmailDuplicateGuard {
    private const val WINDOW_MS = 15 * 60 * 1000L
    private const val MAX_ENTRIES = 200
    private const val MS_PER_MINUTE = 60_000L
    private val sent = ConcurrentHashMap<String, Long>()

    fun record(key: String, nowMs: Long) {
        sent[key] = nowMs
        if (sent.size > MAX_ENTRIES) sent.entries.removeIf { nowMs - it.value > WINDOW_MS }
    }

    /** Empty when this exact write was not dispatched within the last fifteen minutes. */
    fun warning(key: String, nowMs: Long, arabic: Boolean): String {
        val earlier = sent[key]?.takeIf { nowMs - it in 0..WINDOW_MS } ?: return ""
        val minutes = (nowMs - earlier) / MS_PER_MINUTE
        return words(arabic, "\n\nتنبيه: أُرسل الطلب نفسه تماماً قبل %s دقيقة. تأكد أنك تريد تكراره.", minutes)
    }

    internal fun clear() = sent.clear()
}
