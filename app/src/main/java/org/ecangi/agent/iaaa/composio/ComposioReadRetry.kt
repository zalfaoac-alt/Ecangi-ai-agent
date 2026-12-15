package org.ecangi.agent.iaaa.composio

/** A single retry only for the reviewed, unpriced Gmail read operation; never for an audit or write. */
internal object ComposioReadRetry {
    fun eligible(review: ComposioClient.Reviewed, first: ComposioFailure): Boolean =
        review.toolkit == "gmail" && review.tier == ComposioGate.Tier.READ_ONLY && !review.showsChargeWarning &&
            review.slug in setOf(GmailReadSummary.SLUG, GmailReadSummary.MESSAGE_SLUG, GmailReadSummary.THREAD_SLUG) &&
            first.charge == null && (first.timedOut || first.httpStatus?.let { it in HTTP_SERVER_ERROR_FIRST..HTTP_SERVER_ERROR_LAST } == true)
}

private const val HTTP_SERVER_ERROR_FIRST = 500
private const val HTTP_SERVER_ERROR_LAST = 599
