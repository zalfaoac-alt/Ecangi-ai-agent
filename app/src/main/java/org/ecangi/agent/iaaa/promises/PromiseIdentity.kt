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
        return Evidence(row.sourceAccount, row.sourceThreadId, row.track?.found?.kind ?: row.kind, party, quote)
    }

    /** The date the source gave. A date moved later never makes one commitment look like another. */
    fun dedupeKey(row: PromiseRecord): DeadlineKey {
        val found = row.track?.found
        return DeadlineKey(evidence(row), if (found == null) row.evidenceDate ?: row.due else found.due)
    }

    fun sourceKey(row: PromiseRecord) = SourceKey(evidence(row), row.sourceMessageId)

    /** A row whose side the owner corrected is known under both sides, so reading it again right adds nothing. */
    fun knownSources(row: PromiseRecord): List<SourceKey> = sourceKey(row).let { key ->
        listOf(key, key.copy(evidence = key.evidence.copy(kind = row.kind))).distinct()
    }

    /** [row] as a commitment of [scope], for a conversation that was first saved under that scope. */
    fun under(scope: String, row: PromiseRecord): PromiseRecord =
        row.copy(id = PromiseScanCollection.digest("$scope:${row.id}"), sourceAccount = scope)

    private fun encodedEvidence(key: Evidence) = JSONArray(
        listOf(key.account, key.thread, key.kind.name, key.party, key.quote)
    )

    fun restoreIdentity(row: PromiseRecord): String = encodedEvidence(evidence(row)).apply {
        dedupeKey(row).due?.let { put(it.toString()) }
    }.toString()

    fun restoreSourceIdentity(row: PromiseRecord): String =
        encodedEvidence(evidence(row)).put(row.sourceMessageId).toString()
}
