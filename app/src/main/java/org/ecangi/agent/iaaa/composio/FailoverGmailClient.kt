package org.ecangi.agent.iaaa.composio

import org.json.JSONObject

/**
 * Composio first; when it cannot serve Gmail, Google directly. The switch happens only while a request is still being
 * reviewed, before the owner approves and before anything is sent. A mail whose sending failed or is uncertain is
 * therefore never sent again by the other route.
 */
internal class FailoverGmailClient(
    credential: () -> String, sessions: ComposioSessionStore, private val direct: DirectGmail,
    http: okhttp3.OkHttpClient = okhttp3.OkHttpClient(),
    private val clock: () -> Long = { System.nanoTime() / NANOS_PER_MILLI }
) : ComposioClient(credential, sessions, http) {
    private var directSince: Long? = null

    /** Some minutes on one route: approval and execution see the same review, and no step waits for a dead service. */
    private fun onDirect(): Boolean = directSince?.let { clock() - it < STAY_MS } == true

    @Synchronized override fun review(slug: String, allowSessionChanges: Boolean): Reviewed =
        if (!direct.supports(slug)) super.review(slug, allowSessionChanges)
        // A caller that may not change anything (a self-check) measures Composio itself, even while mail goes direct.
        else if (allowSessionChanges && onDirect()) direct.reviewed(slug)
        else try {
            super.review(slug, allowSessionChanges)
        } catch (e: ComposioFailure) {
            // The self-check must see Composio's failure; Stop or his exclusion of the account is not a failure of it.
            if (!allowSessionChanges || Thread.currentThread().isInterrupted || e.byHisChoice) throw e
            directSince = clock()
            direct.reviewed(slug)
        }

    @Synchronized override fun execute(review: Reviewed, account: String, arguments: JSONObject,
                                       allowSessionChanges: Boolean, mayRetry: () -> Boolean): Execution {
        if (review.session != DirectGmail.SESSION) return try {
            super.execute(review, account, arguments, allowSessionChanges, mayRetry)
        } catch (e: ComposioFailure) {
            // This call is not repeated here: he approved one account. His next Gmail request goes direct.
            val gmailRead = review.toolkit == "gmail" && review.tier == ComposioGate.Tier.READ_ONLY
            val switch = gmailRead && allowSessionChanges && !e.byHisChoice
            if (switch && !Thread.currentThread().isInterrupted) directSince = clock()
            throw e
        }
        if (review.accounts.none { it.id == account }) throw ComposioFailure(ComposioError.PROVIDER)
        // Exclusion is asked again by the mailbox itself, up to the last step before a send.
        if (review.silent && AccountRules.needsApproval(account)) throw ComposioFailure.excluded()
        return direct.execute(review.slug, arguments, dispatchFence::check)
    }

    @Synchronized override fun toolkits(toolkit: String?): List<Toolkit> {
        val wanted = toolkit == null || toolkit.equals("gmail", true)
        val listed = try { super.toolkits(toolkit) } catch (e: ComposioFailure) {
            if (wanted) emptyList() else throw e
        }
        val connected = listed.any { it.slug.equals("gmail", true) && it.connected }
        return if (!wanted || connected) listed
            else listed.filterNot { it.slug.equals("gmail", true) } + direct.toolkit()
    }

    /** After his approval the route is the approved one, however long he or the network took. */
    private fun approvedDirect(approved: Reviewed) = approved.session == DirectGmail.SESSION

    @Synchronized override fun recheck(approved: Reviewed, slug: String): Reviewed =
        if (approvedDirect(approved) && direct.supports(slug)) direct.reviewed(slug) else super.recheck(approved, slug)

    override fun stageReplyFile(file: GmailAttachmentFiles.Snapshot, approved: Reviewed): JSONObject =
        if (approvedDirect(approved)) direct.stage(file) else super.stageReplyFile(file, approved)

    override fun downloadAttachment(data: JSONObject?, part: GmailAttachmentRequest.Part,
                                    approved: Reviewed): ByteArray =
        if (approvedDirect(approved)) direct.take(data) else super.downloadAttachment(data, part, approved)

    private companion object {
        const val STAY_MS = 10 * 60_000L
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
