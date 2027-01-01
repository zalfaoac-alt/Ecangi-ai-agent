package org.ecangi.agent.iaaa.radar

import org.ecangi.agent.iaaa.composio.ComposioClient
import org.ecangi.agent.iaaa.composio.ComposioGate
import org.ecangi.agent.iaaa.composio.GmailReadSummary
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarGmailReadScopeTest {
    @Test fun allowsOnlyExactNoChargeGmailReadsAndPinsAccount() {
        val scope = RadarGmailReadScope()
        val review = ComposioClient.Reviewed("session", GmailReadSummary.SLUG, "gmail", "read",
            ComposioGate.Tier.READ_ONLY, emptyList(), "version", false)
        assertTrue(scope.permits(review))
        assertFalse(scope.permits(review.copy(slug = "GMAIL_SEND_EMAIL")))
        assertFalse(scope.permits(review.copy(showsChargeWarning = true)))
        assertFalse(scope.permits(review.copy(tier = ComposioGate.Tier.STRICT)))
        assertTrue(scope.bind("first", "client"))
        assertTrue(scope.bind("first", "client"))
        assertFalse(scope.bind("second", "client"))
        assertFalse(scope.bind("first", "changed"))
    }
}
