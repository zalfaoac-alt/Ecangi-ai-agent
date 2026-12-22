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
        val text = listOf(record.counterpartyName, record.counterpartyAddress, record.what, record.evidenceQuote)
        val identifiers = listOf(record.id, record.sourceThreadId, record.sourceMessageId)
        require(text.all(::unredactedAndSafe) && identifiers.all(::safeIdentifier)) {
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
        val party = validAddress(record.counterpartyAddress) && name.isNotBlank() && name.length <= LABEL_LIMIT
        val text = listOf(record.what, record.evidenceQuote)
        return party && name.none(Char::isISOControl) && text.all { it.isNotBlank() && it.length <= TEXT_LIMIT }
    }

    private fun validTime(record: PromiseRecord): Boolean =
        record.createdAt >= 0 && record.due?.year?.let { it in 1..MAX_CALENDAR_YEAR } != false

    private fun anchoredDateValid(record: PromiseRecord, anchor: LocalDate): Boolean =
        anchor.year in 1..MAX_CALENDAR_YEAR && (record.due == null || record.due == anchor)

    /**
     * Identifiers are made by Eagle (SHA-256) or Gmail (16 hexadecimal characters), not typed by anyone. Their random
     * digits often look like a card number, which used to reject about 4 of 100 real promises and their whole scan.
     * Any other identifier still may not be a bare number or carry a key.
     */
    private fun safeIdentifier(value: String): Boolean = account.matches(value) || gmailId.matches(value) ||
        value.any(Char::isLetter) && unredactedAndSafe(value.replace(digit, "x")) || unredactedAndSafe(value)

    private val gmailId = Regex("[a-f0-9]{16}")
    private val digit = Regex("[0-9]")

    private fun unredactedAndSafe(value: String): Boolean {
        val ascii = buildString(value.length) {
            for (ch in value) append(if (Character.isDigit(ch)) '0' + Character.digit(ch, DECIMAL_RADIX) else ch)
        }
        return GmailPrivacyMask.mask(ascii) == ascii && BackupSecretValues.text(value) == value &&
            "[code hidden]" !in value && "[card number hidden]" !in value
    }

}
