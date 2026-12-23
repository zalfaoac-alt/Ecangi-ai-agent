package org.ecangi.agent.iaaa.promises

import org.json.JSONArray
import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale

/** Dedupe otherwise identical commitments by verified deadline, but never duplicate one exact source. */
internal object PromiseIdentity {
    private val spaces = Regex("[\\s\\p{Z}]+")
    data class Evidence(val account: String?, val thread: String, val kind: PromiseKind,
                        val party: String, val quote: String)
    data class DeadlineKey(val evidence: Evidence, val due: LocalDate?)
    data class SourceKey(val evidence: Evidence, val message: String)

    private fun evidence(row: PromiseRecord): Evidence {
        val address = row.counterpartyAddress
        val party = if (address.isEmpty()) row.counterpartyName
            else address.substringBeforeLast('@') + "@" + address.substringAfterLast('@').lowercase(Locale.ROOT)
        val quote = spaces.replace(Normalizer.normalize(row.evidenceQuote, Normalizer.Form.NFC), " ").trim()
        return Evidence(row.sourceAccount, row.sourceThreadId, row.kind, party, quote)
    }

    fun dedupeKey(row: PromiseRecord) = DeadlineKey(evidence(row), row.evidenceDate ?: row.due)
    fun sourceKey(row: PromiseRecord) = SourceKey(evidence(row), row.sourceMessageId)

    private fun encodedEvidence(key: Evidence) = JSONArray(
        listOf(key.account, key.thread, key.kind.name, key.party, key.quote)
    )

    fun restoreIdentity(row: PromiseRecord): String = encodedEvidence(evidence(row)).apply {
        dedupeKey(row).due?.let { put(it.toString()) }
    }.toString()

    fun restoreSourceIdentity(row: PromiseRecord): String =
        encodedEvidence(evidence(row)).put(row.sourceMessageId).toString()
}
