package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.Formats
import java.time.Instant
import java.time.ZoneId

/**
 * Owner's rule (Dec 12 2026): every question, answer and report carries a visible time, always written in English
 * ("Dec 12, 2026, 9:40 PM"). Raw epoch milliseconds are never shown: they are unreadable and the secret filter masks
 * long digit runs as card numbers, which turned report times into "•••".
 */
object Stamp {
    private val FULL get() = Formats.formatter("MMM d, uuuu, h:mm a")
    private val SHORT get() = Formats.formatter("MMM d, h:mm a")

    fun full(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String = FULL.format(Instant.ofEpochMilli(ms).atZone(zone))
    fun short(at: Instant, zone: ZoneId = ZoneId.systemDefault()): String = SHORT.format(at.atZone(zone))
}
