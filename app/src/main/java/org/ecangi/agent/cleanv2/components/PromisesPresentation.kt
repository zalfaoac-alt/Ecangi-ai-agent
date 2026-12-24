package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.R
import org.ecangi.agent.iaaa.promises.CommitmentChannel
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class PromisesNotice(val resource: Int, val count: Int? = null, val detail: String? = null)

internal object PromisesPresentation {
    private const val MIN_ACCOUNT_LABEL_WIDTH = 12
    /** Every source together: mail, chats, files and WhatsApp in one list, most urgent first. */
    const val EVERYTHING = "*"
    val beirut: ZoneId = ZoneId.of("Asia/Beirut")
    private val englishDate = DateTimeFormatter.ofPattern("EEE dd MMM uuuu", Locale.ENGLISH)

    fun date(date: LocalDate): String = date.format(englishDate)
    fun scopes(records: List<PromiseRecord>, scannedAccount: String? = null): List<String> =
        (records.map { it.sourceAccount.orEmpty() } + listOfNotNull(scannedAccount))
            .distinct().sortedWith(compareBy({ it.isEmpty() }, { it }))
    fun scopeSuffix(scope: String, all: List<String>): String {
        val width = (MIN_ACCOUNT_LABEL_WIDTH..scope.length).firstOrNull { size ->
            all.none { it != scope && it.startsWith(scope.take(size)) }
        } ?: scope.length
        return scope.take(width)
    }
    fun open(records: List<PromiseRecord>, kind: PromiseKind, scope: String = ""): List<PromiseRecord> = records
        .filter { it.status == PromiseStatus.OPEN && it.kind == kind && shows(scope, it) }
        .sortedWith(compareBy(nullsLast()) { it.due })
    fun reviewNotice(record: PromiseRecord): Int? = R.string.promises_review_unconfirmed
        .takeIf { record.needsReview && record.status == PromiseStatus.OPEN }
    // A matching quote verifies the wording, not whether the sender really committed to act.
    fun evidenceNotice(record: PromiseRecord): Int? =
        reviewNotice(record) ?: R.string.promises_proposal.takeIf { record.status == PromiseStatus.OPEN }
    fun mailUrl(threadId: String): String? = threadId.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,128}")) }
        ?.let { "https://mail.google.com/mail/#all/$it" }
    /** Where the original can be opened: the mail, or the file itself. A chat has no address of its own. */
    fun sourceUrl(record: PromiseRecord): String? = when (record.track?.origin?.channel) {
        null, CommitmentChannel.GMAIL -> mailUrl(record.sourceThreadId)
        CommitmentChannel.FILE -> record.track.origin.uri.takeIf { it.startsWith("content://") }
        else -> null
    }
    fun scanNotice(count: Int?, notConnected: Boolean, partial: Boolean = false): PromisesNotice = when {
        notConnected -> PromisesNotice(R.string.promises_not_connected)
        count == null || count < 0 -> PromisesNotice(R.string.promises_scan_failed)
        partial -> PromisesNotice(R.string.promises_scan_partial, count)
        else -> PromisesNotice(R.string.promises_scan_done, count)
    }
    fun reminderMinute(at: LocalDateTime, deviceZone: ZoneId): LocalDateTime? {
        val beirutOffset = beirut.rules.getValidOffsets(at).singleOrNull() ?: return null
        val deviceTime = at.atOffset(beirutOffset).atZoneSameInstant(deviceZone)
        return deviceTime.toLocalDateTime().takeIf { deviceZone.rules.getValidOffsets(it).size == 1 }
    }
}

/** Is [row] part of the chosen list: one account, or every source together. */
internal fun shows(scope: String, row: PromiseRecord): Boolean =
    scope == PromisesPresentation.EVERYTHING || row.sourceAccount.orEmpty() == scope
