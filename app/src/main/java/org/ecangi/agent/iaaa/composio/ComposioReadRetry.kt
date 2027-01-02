package org.ecangi.agent.iaaa.composio

/**
 * A single retry for an unpriced read in any connected app; never for an audit, a write or anything that costs. The
 * catalog's "read" label is not enough: the name of the operation must not say that it does something, and in mail,
 * GitHub and Drive it must be one [ReadContract] knows.
 */
internal object ComposioReadRetry {
    fun eligible(review: ComposioClient.Reviewed, first: ComposioFailure): Boolean =
        ComposioGate.effectiveTier(review.toolkit, review.slug, review.tier) == ComposioGate.Tier.READ_ONLY &&
            !review.showsChargeWarning && !ComposioMoney.acts(review.slug) &&
            first.charge == null && (first.timedOut || first.httpStatus?.let {
                it in HTTP_SERVER_ERROR_FIRST..HTTP_SERVER_ERROR_LAST } == true)
}

private const val HTTP_SERVER_ERROR_FIRST = 500
private const val HTTP_SERVER_ERROR_LAST = 599
