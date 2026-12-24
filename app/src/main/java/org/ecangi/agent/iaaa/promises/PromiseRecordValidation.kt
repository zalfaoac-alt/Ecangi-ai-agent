package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.composio.GmailPrivacyMask
import org.ecangi.agent.iaaa.deepmemory.BackupSecretValues
import java.time.LocalDate

/** Shared validation for imported, scanned and already persisted promise rows. */
internal object PromiseRecordValidation {
    private const val MAX_CALENDAR_YEAR = 9999
    private const val ADDRESS_LIMIT = 254
    private const val LOCAL_ADDRESS_LIMIT = 64
    private const val LABEL_LIMIT = 254
    private const val TEXT_LIMIT = 200
    private const val DECIMAL_RADIX = 10
    val account = Regex("[a-f0-9]{64}")
    private val promiseId = Regex("[A-Za-z0-9_-]{1,128}")
    private val digitRun = Regex("[0-9]+")
    private val sourceId = Regex("[A-Za-z0-9_-]{6,64}")
    private val address = Regex("[A-Za-z0-9.!#\$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9.-]+[.][A-Za-z]{2,}")

    private val domainLabel = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")

    private fun validAddress(value: String): Boolean {
        if (value.length > ADDRESS_LIMIT || !address.matches(value)) return false
        val local = value.substringBefore('@')
        return local.length <= LOCAL_ADDRESS_LIMIT && !local.startsWith('.') && !local.endsWith('.') && ".." !in local &&
            value.substringAfter('@').split('.').all(domainLabel::matches)
    }

    fun validate(record: PromiseRecord) {
        val anchor = record.evidenceDate
        require(anchor == null || anchoredDateValid(record, anchor)) { "Invalid promise date identity" }
        require(PromiseReminderHistory.valid(record.reminderHistory)) { "Invalid promise reminder history" }
        require(validIdentity(record) && validContent(record) && validTime(record)) { "Invalid promise record" }
        val text = listOf(record.counterpartyName, record.counterpartyAddress, record.what, record.evidenceQuote) +
            record.track?.let(CommitmentTrackCodec::texts).orEmpty()
        // Opaque identifiers are already limited to letters, digits, "_" and "-". A long run of digits in one is just
        // part of the identifier, not a card or code, so runs are collapsed; key-like shapes are still refused.
        val opaque = listOf(record.id, record.sourceThreadId, record.sourceMessageId).map { digitRun.replace(it, "d") }
        require((text + opaque).all(::unredactedAndSafe)) {
            "A promise contained protected data"
        }
    }

    private fun validIdentity(record: PromiseRecord): Boolean {
        val scope = record.sourceAccount?.let(account::matches) != false
        val source = sourceId.matches(record.sourceThreadId) && sourceId.matches(record.sourceMessageId)
        return scope && source && promiseId.matches(record.id)
    }

    private fun validContent(record: PromiseRecord): Boolean {
        val name = record.counterpartyName
        val channel = record.track?.origin?.channel ?: CommitmentChannel.GMAIL
        // Only mail always names an address; a chat, a file or WhatsApp may know the other side by name alone.
        val noAddress = channel != CommitmentChannel.GMAIL && record.counterpartyAddress.isEmpty()
        val address = noAddress || validAddress(record.counterpartyAddress)
        val party = address && name.isNotBlank() && name.length <= LABEL_LIMIT
        val text = listOf(record.what, record.evidenceQuote)
        if (record.track?.let(CommitmentTrackCodec::valid) == false) return false
        return party && name.none(Char::isISOControl) && text.all { it.isNotBlank() && it.length <= TEXT_LIMIT }
    }

    private fun validTime(record: PromiseRecord): Boolean =
        record.createdAt >= 0 && record.due?.year?.let { it in 1..MAX_CALENDAR_YEAR } != false

    private fun anchoredDateValid(record: PromiseRecord, anchor: LocalDate): Boolean =
        anchor.year in 1..MAX_CALENDAR_YEAR && (record.due == null || record.due == anchor)

    private fun unredactedAndSafe(value: String): Boolean {
        val ascii = buildString(value.length) {
            for (ch in value) append(if (Character.isDigit(ch)) '0' + Character.digit(ch, DECIMAL_RADIX) else ch)
        }
        return GmailPrivacyMask.mask(ascii) == ascii && BackupSecretValues.text(value) == value &&
            "[code hidden]" !in value && "[card number hidden]" !in value
    }

}
