package org.ecangi.agent.iaaa.radar

import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.composio.ComposioRun
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import org.ecangi.agent.iaaa.composio.ComposioClient
import org.ecangi.agent.iaaa.composio.ComposioGate
import org.ecangi.agent.iaaa.composio.GmailReadSummary

/** Native-only, attended radar session. Never widen the existing connector permissions. */
internal class RadarGmailReadScope(private val current: () -> Boolean = { true }) :
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RadarGmailReadScope>
    private var account: String? = null
    private var clientVersion: String? = null

    fun active(): Boolean = current()

    fun permits(review: ComposioClient.Reviewed): Boolean =
        active() && review.toolkit == "gmail" && review.tier == ComposioGate.Tier.READ_ONLY &&
            !review.showsChargeWarning &&
            review.slug in setOf(GmailReadSummary.SLUG, GmailReadSummary.MESSAGE_SLUG)

    @Synchronized fun bind(accountId: String, clientScope: String): Boolean {
        if (account == null) { account = accountId; clientVersion = clientScope }
        return account == accountId && clientVersion == clientScope
    }

    @Synchronized fun boundAccount(): String? = account
}

internal class RadarGmailSession(val approval: SessionToolApproval, val generation: Long, val query: String,
    current: () -> Boolean = { true }) {
    val boundary = RadarGmailReadScope(current)
    val connector = ComposioRun(approval)
}
