package org.ecangi.agent.iaaa.promises

import java.time.Duration

/**
 * How far one version of a file was read. A file that could not be read is tried again after one hour, then two, four
 * and so on, and given up only after [MOST] tries; what was read of it before stays read. A new version starts afresh.
 */
internal class FileProgress private constructor(
    val entry: CommitmentFiles.Entry, val reached: Int, val failures: Int, private val failedAt: Long,
    private val done: Boolean
) {
    /** Nothing more to do for this version: read to its end, or given up. */
    val finished: Boolean get() = done || failures >= MOST

    fun due(now: Long): Boolean = failures == 0 || now < failedAt ||
        now - failedAt >= HOUR * (1L shl (failures - 1)) - EARLY

    fun read(next: Int?) = FileProgress(entry, next ?: reached, 0, 0, next == null)
    fun failed(now: Long) = FileProgress(entry, reached, failures + 1, now, false)

    val text: String get() = when {
        done -> stamp(entry)
        failures > 0 -> "${stamp(entry)}@$reached@$failures@$failedAt"
        else -> "${stamp(entry)}@$reached"
    }

    companion object {
        const val MOST = 6
        private const val EARLY_MINUTES = 5L
        private const val REACHED = 0
        private const val FAILURES = 1
        private const val FAILED_AT = 2
        private val HOUR = Duration.ofHours(1).toMillis()
        private val EARLY = Duration.ofMinutes(EARLY_MINUTES).toMillis()

        private fun stamp(entry: CommitmentFiles.Entry): String = "${entry.modified}:${entry.size}"

        fun of(saved: String?, entry: CommitmentFiles.Entry): FileProgress {
            val parts = saved.orEmpty().split('@')
            val same = parts.first() == stamp(entry)
            val numbers = if (same) parts.drop(1).map { it.toLongOrNull() ?: 0 } else emptyList()
            fun number(place: Int) = numbers.getOrElse(place) { 0 }
            return FileProgress(entry, number(REACHED).toInt(), number(FAILURES).toInt(), number(FAILED_AT),
                same && numbers.isEmpty())
        }
    }
}
