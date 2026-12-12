package org.ecangi.agent.iaaa.business

import java.time.ZoneId
import java.util.Currency

internal enum class CustomerLocale { AR_MSA, AR_LB, EN, FR }
internal enum class BusinessStatus { ACTIVE, PAUSED }
internal enum class NumberVerification { UNVERIFIED, VERIFIED }

private val localId = Regex("[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?")
private val providerId = Regex("[0-9]{1,32}")
private val e164Syntax = Regex("[+][1-9][0-9]{1,14}")
internal fun requireBusinessId(value: String) = require(localId.matches(value)) { "Invalid business identifier" }
internal fun requireCurrency(value: String) = require(value != "XXX" && Currency.getInstance(value).currencyCode == value)
internal fun requireText(value: String, max: Int) = require(value.isNotBlank() && value.length <= max)
internal fun requireOptionalText(value: String?, max: Int) { if (value != null) requireText(value, max) }

internal data class OpeningHours(val day: Int, val startMinute: Int, val endMinute: Int) {
    init { require(day in 1..7 && startMinute in 0..1439 && endMinute in 1..1440 && startMinute < endMinute) }
}

internal data class BusinessProfile(
    val id: String, val displayName: String, val legalName: String?, val type: String,
    val locale: CustomerLocale, val timezone: String, val currency: String, val status: BusinessStatus,
    val hours: List<OpeningHours> = emptyList()
) {
    init {
        requireBusinessId(id); requireText(displayName, 160); requireOptionalText(legalName, 160); requireText(type, 100)
        requireText(timezone, 100); ZoneId.of(timezone); requireCurrency(currency)
        require(hours.size <= 84)
        hours.groupBy(OpeningHours::day).values.forEach { sameDay ->
            require(sameDay.sortedBy(OpeningHours::startMinute).zipWithNext().none { (a, b) -> a.endMinute > b.startMinute })
        }
    }
}

/** Explicit ownership bound to the provider number ID and its canonical displayed international number. */
internal data class BusinessChannel(
    val businessId: String, val metaAccountId: String, val wabaId: String, val phoneNumberId: String,
    val displayNumber: String, val displayName: String, val verification: NumberVerification
) {
    init {
        requireBusinessId(businessId)
        require(listOf(metaAccountId, wabaId, phoneNumberId).all(providerId::matches))
        require(e164Syntax.matches(displayNumber)); requireText(displayName, 160)
    }
}
