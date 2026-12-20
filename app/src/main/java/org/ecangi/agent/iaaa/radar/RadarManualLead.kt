package org.ecangi.agent.iaaa.radar

import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale

/** Owner-supplied material is a lead only. Merely naming a URL never confirms its content. */
internal object RadarManualLead {
    private const val MAX_TITLE = 240
    private const val MAX_URL = 2048
    private const val HTTPS_PORT = 443

    fun create(title: String, url: String, now: Instant): OpportunityRecord? {
        val cleanTitle = title.trim()
        val source = url.trim()
        if (cleanTitle.length !in 1..MAX_TITLE || source.length !in 1..MAX_URL) return null
        val uri = runCatching { URI(source) }.getOrNull()?.takeIf(::safeSource)
        return uri?.let { build(cleanTitle, source, it, now) }
    }

    private fun build(cleanTitle: String, source: String, uri: URI, now: Instant): OpportunityRecord {
        val identity = MessageDigest.getInstance("SHA-256").digest(uri.normalize().toString().toByteArray())
            .joinToString("") { "%02x".format(it) }
        val notice = OpportunityNotice("manual:" + uri.host.lowercase(Locale.ROOT), identity,
            NoticeCategory.STRATEGIC_TARGET, cleanTitle, null, null, null, Audience.UNKNOWN,
            null, null, NoticeOrigin.LEAD)
        return OpportunityRecord(notice, Verification.UNVERIFIED,
            setOf(EvidenceReference("manual", identity, source, null, now, false)), null)
    }

    private fun safeSource(uri: URI): Boolean = uri.scheme.equals("https", true) &&
        !uri.host.isNullOrBlank() && uri.userInfo == null && uri.port in setOf(-1, HTTPS_PORT) &&
        uri.rawQuery == null && uri.rawFragment == null
}
