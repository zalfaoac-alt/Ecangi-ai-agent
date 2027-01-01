package org.ecangi.agent.iaaa.radar

import java.net.URI
import java.time.Instant
import java.util.Locale

internal enum class SourcePermission { VERIFIED, PROHIBITED, UNKNOWN }
internal enum class AcquisitionMethod { API, FEED, PERMITTED_WEB, GMAIL, MANUAL }

internal data class SourcePolicy(
    val id: String,
    val publisher: String,
    val domains: Set<String>,
    val method: AcquisitionMethod,
    val permission: SourcePermission,
    val official: Boolean,
    val approvalRequired: Boolean = false,
    val approved: Boolean = false
) {
    init {
        require(id.isNotBlank() && publisher.isNotBlank() && domains.isNotEmpty())
        require(domains.all { host -> host.isNotBlank() && host.none { it.isWhitespace() || it in "/:@*" } })
    }
}

/** Enforces explicit per-source permission. No guessed API approval, links or domains. */
internal class OpportunitySourceRegistry(policies: List<SourcePolicy>) {
    private val byId = policies.associate { it.id to it.copy(domains = it.domains.toSet()) }

    init {
        require(byId.size == policies.size)
    }

    fun canAcquire(id: String): Boolean {
        val policy = byId[id] ?: return false
        return policy.permission == SourcePermission.VERIFIED && (!policy.approvalRequired || policy.approved)
    }

    fun confirms(notice: OpportunityNotice, evidence: SourceEvidence, now: Instant): Boolean {
        val policy = byId[evidence.sourceId] ?: return false
        return trustedOrigin(policy, notice) && validReceipt(evidence, now) &&
            evidence.documentedNotice == notice && isOfficialUrl(evidence.url, policy.domains) &&
            evidence.quote.contains(notice.title)
    }

    // Gmail and unstructured model leads require separate authoritative verification.
    private fun trustedOrigin(policy: SourcePolicy, notice: OpportunityNotice): Boolean =
        canAcquire(policy.id) && policy.official && policy.publisher == notice.publisher &&
            notice.origin == NoticeOrigin.STRUCTURED_OFFICIAL && policy.method != AcquisitionMethod.GMAIL

    private fun validReceipt(evidence: SourceEvidence, now: Instant): Boolean =
        evidence.receiptId.isNotBlank() && evidence.httpStatus in HTTP_SUCCESS_START..HTTP_SUCCESS_END &&
            !evidence.observedAt.isAfter(now) && evidence.quote.isNotBlank() &&
            evidence.rawText.contains(evidence.quote)

    private fun isOfficialUrl(url: String, domains: Set<String>): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.ROOT)
        return host != null && uri.scheme.equals("https", ignoreCase = true) && uri.userInfo == null &&
            (uri.port == -1 || uri.port == HTTPS_PORT) && domains.any { it.lowercase(Locale.ROOT) == host }
    }

    private companion object {
        const val HTTP_SUCCESS_START = 200
        const val HTTP_SUCCESS_END = 299
        const val HTTPS_PORT = 443
    }
}
