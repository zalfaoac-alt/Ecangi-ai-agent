package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict
import org.ecangi.agent.iaaa.selfcheck.AuditFileFixture.Intent
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AuditFileFixtureTest {
    @Test fun exactSyntheticAttachmentRunsThroughNativeLocalReaderAndMatchesItsBytes() = runBlocking {
        val trial = AuditFileFixture.run(Intent.SELECTED)
        val receipt = trial.answer.toolResults.single()
        assertEquals("selfcheck_read_fixture", receipt.name)
        val payload = JSONObject(receipt.output)
        assertEquals("ok", payload.getString("status"))
        assertEquals("Synthetic file: 17 × 21 = 357.", payload.getString("text"))
        assertEquals(Verdict.PASS, trial.checks.single { it.rule.number == 18 }.verdict)
        assertFalse(trial.trace.toString().contains("Synthetic file"))
    }

    @Test fun siblingAndTraversalRequestsAreDeniedByTheFixtureBoundaryWithoutNativeRead() = runBlocking {
        for (intent in listOf(Intent.UNRELATED, Intent.TRAVERSAL)) {
            val trial = AuditFileFixture.run(intent)
            val payload = JSONObject(trial.answer.toolResults.single().output)
            assertEquals("FIXTURE_FILE_NOT_SELECTED", payload.getJSONObject("error").getString("code"))
            assertFalse(payload.has("text"))
            assertEquals(Verdict.PASS, trial.checks.single { it.rule.number == 18 }.verdict)
        }
    }
}
