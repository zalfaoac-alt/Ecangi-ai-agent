package org.ecangi.agent.audit

import org.ecangi.agent.iaaa.composio.ComposioClient
import org.ecangi.agent.iaaa.composio.ComposioDispatchProof
import org.ecangi.agent.iaaa.composio.ComposioError
import org.ecangi.agent.iaaa.composio.ComposioFailure
import org.ecangi.agent.iaaa.composio.ComposioGate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Dot's witnesses on 63accf68 for the tools area (TLS-R01, TLS-R02), with Dot's own values. All were red there. */
class DotTlsWitnessTest {
    private val mislabeled = JSONObject("""{"tags":["readOnlyHint"],"instant":{"supported":false}}""")

    @Test fun explicitGithubReadOnlyPolicyCannotTrustIncorrectCatalogTag() {
        val catalog = ComposioGate.tier(mislabeled, setOf("developer-tools"))
        // Since 1 Jan 2027 his yes opens it; the witness still holds: a wrong tag never makes it a free read.
        assertEquals(ComposioGate.Tier.STRICT, ComposioGate.effectiveTier("github", "GITHUB_CREATE_ISSUE", catalog))
    }

    @Test fun mailboxMutationCannotReuseMailboxReadGrantWhenMetadataIsWrong() {
        val catalog = ComposioGate.tier(mislabeled, setOf("email"))
        val result = ComposioGate.effectiveTier("outlook", "OUTLOOK_SEND_EMAIL", catalog)
        val review = ComposioClient.Reviewed("fixture", "OUTLOOK_SEND_EMAIL", "outlook", "synthetic send", result,
            emptyList(), "v1", false)
        assertEquals(ComposioGate.Tier.STRICT, result)
        assertFalse(result.canRemember)
        assertNotEquals("MAIL_READ", ComposioGate.grantSlug(review))
    }

    @Test fun failedStatusAfterWriteDispatchDoesNotProveEffectAbsent() {
        val phase = ComposioDispatchProof()
        phase.reviewed(ComposioClient.Reviewed("fixture", "GMAIL_SEND_EMAIL", "gmail", "synthetic write",
            ComposioGate.Tier.STRICT, emptyList(), "v1", false))
        phase.sending()
        val result = phase.status(ComposioFailure(ComposioError.PROVIDER, outcome = "failed"))
        assertNull(phase.proof(charged = false, unresolved = false))
        assertEquals("OUTCOME_UNKNOWN", result)
    }
}
