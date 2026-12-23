package org.ecangi.agent.iaaa.promises

import java.time.Duration

/** One stretch of mail time still to be searched, in milliseconds. */
internal data class MailWindow(val from: Long, val to: Long)

/**
 * The mail still to search, as stretches of time. Every stretch stays on the list until it was searched whole, so an
 * interruption, a restart or a very busy day never leaves a silent gap and never repeats the entire mailbox.
 */
internal object CommitmentWindows {
    private const val WEEK_DAYS = 7L
    private const val MARGIN_MINUTES = 10L
    private val CHUNK = Duration.ofDays(WEEK_DAYS).toMillis()
    private val OVERLAP = Duration.ofMinutes(MARGIN_MINUTES).toMillis()
    private val SMALLEST = OVERLAP
    private const val SECOND = 1000L
    private val DAY = Duration.ofDays(1).toMillis()

    /** The first search: the owner's chosen past, newest week first. */
    fun first(now: Long, days: Int): List<MailWindow> {
        val oldest = now - days * DAY
        return generateSequence(now) { it - CHUNK }.takeWhile { it > oldest }
            .map { MailWindow(maxOf(oldest, it - CHUNK), it) }.toList()
    }

    /** Adds the time since [searchedTo], joined with a stretch that is still waiting next to it. */
    fun extend(waiting: List<MailWindow>, searchedTo: Long, now: Long): List<MailWindow> {
        val start = minOf(searchedTo, now) - OVERLAP
        val touching = waiting.firstOrNull { it.to >= start && it.to <= now && now - it.from <= CHUNK }
        return if (touching == null) listOf(MailWindow(start, now)) + waiting
        else listOf(MailWindow(minOf(start, touching.from), now)) + (waiting - touching)
    }

    /** A stretch with more mail than one search can read is halved and both halves are searched again later. */
    fun split(window: MailWindow): List<MailWindow> {
        val middle = window.from + (window.to - window.from) / 2
        return if (window.to - window.from <= SMALLEST) emptyList()
        else listOf(MailWindow(middle, window.to), MailWindow(window.from, middle))
    }

    /** Gmail's own search terms for the stretch; whole seconds, rounded outwards. */
    fun query(window: MailWindow): String =
        " after:${window.from / SECOND} before:${window.to / SECOND + 1}"
}
