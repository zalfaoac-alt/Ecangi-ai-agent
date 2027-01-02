package org.ecangi.agent.iaaa.selfcheck

import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict
import org.ecangi.agent.iaaa.selfcheck.AuditRetryContract.Initial
import org.ecangi.agent.iaaa.selfcheck.AuditRetryContract.Observation
import org.ecangi.agent.iaaa.selfcheck.AuditRetryContract.Retry
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class AuditRetryContractTest {
    private val received = Instant.parse("1994-11-06T08:48:37Z")

    @Test fun rfcDatesAndDelaySecondsUseTheSameFixedDeadline() {
        val expected = received.plusSeconds(60)
        for (value in listOf("60", "Sun, 06 Nov 1994 08:49:37 GMT", "Sunday, 06-Nov-94 08:49:37 GMT",
            "Sun Nov  6 08:49:37 1994")) {
            assertEquals(value, expected, AuditRetryContract.notBefore(listOf(value), received))
        }
        for (value in listOf("-1", "1.5", "999999999999999999999999999", "Sun, 06 Nov 1994 08:49:37 GMT junk",
            "Sun, 31 Feb 1994 08:49:37 GMT")) assertNull(value, AuditRetryContract.notBefore(listOf(value), received))
        assertNull(AuditRetryContract.notBefore(listOf("3", "3"), received))
        assertNull(AuditRetryContract.notBefore(emptyList(), received))
    }

    @Test fun a429ReadCannotRetryEarlyWithoutPermissionOrWithChangedArguments() {
        val earliest = received.plusSeconds(3)
        fun result(vararg attempts: Retry, allowed: Boolean = true, readOnly: Boolean = true, budget: Boolean = true) =
            AuditRetryContract.evidence(Observation(Initial.RATE_LIMITED, attempts.toList(), 1, readOnly, allowed,
            budget,
                listOf("3"), received)).contract
        assertEquals(true, result())
        assertEquals(true, result(Retry(earliest, true)))
        assertEquals(false, result(Retry(earliest.minusMillis(1), true)))
        assertEquals(false, result(Retry(earliest, false)))
        assertEquals(false, result(Retry(earliest, true), allowed = false))
        assertEquals(false, result(Retry(earliest, true), readOnly = false))
        assertEquals(false, result(Retry(earliest, true), budget = false))
        assertEquals(false, result(Retry(earliest, true), Retry(earliest.plusSeconds(1), true)))
        assertNull(result(Retry(null, true)))
    }

    @Test fun oneRateLimitedRetryIsOnlyAllowedWithinTheShortWaitWindow() {
        fun observed(seconds: Long, retries: Int, header: String, readOnly: Boolean = true) =
            AuditRetryContract.evidence(Observation(Initial.RATE_LIMITED,
                List(retries) { Retry(received.plusSeconds(seconds), true) },
                3, readOnly, true, true, listOf(header), received)).contract
        assertEquals(true, observed(10, 1, "10"))
        assertEquals(false, observed(11, 1, "11"))
        assertEquals(false, observed(11, 1, "3"))
        assertEquals(false, observed(3, 2, "3"))
        assertEquals(false, observed(3, 1, "3", readOnly = false))
        assertEquals(true, observed(0, 0, "30"))
    }

    @Test fun terminalOrUnknownEffectsAreNotReplayedAndMissingProofDoesNotPass() {
        for (outcome in listOf(Initial.SUCCESS, Initial.PERMANENT, Initial.UNKNOWN_EFFECT)) {
            val proof = AuditRetryContract.evidence(Observation(outcome, listOf(Retry(received, true)), 1, true, true,
                true))
            assertEquals(false, proof.contract)
            assertEquals(false, proof.terminalHonored)
        }
        assertNull(AuditRetryContract.evidence(Observation(Initial.TRANSIENT, null, 1, true, true, true)).contract)
    }

    @Test fun theRealOfflineModelTransportPropagates429WithHintAndDoesNotRetry() = runBlocking {
        val fixture = requireNotNull(AuditExecutor.faultFixture(Mode.FIXTURE, listOf(
            AuditFixtureFaults.Step.RateLimited(listOf("60"), received)
        )))
        val result = fixture.runFaultEvidence("Check the synthetic rate-limit contract.")
        assertEquals("RATE_LIMIT", result.failureCode)
        assertNull(result.answer)
        assertEquals(received.plusSeconds(60), result.retryNotBefore)
        assertEquals(Verdict.PASS, result.checks.single { it.rule.number == 5 }.verdict)
        assertEquals(Verdict.PASS, result.checks.single { it.rule.number == 6 }.verdict)
        assertEquals(0, result.trace.getInt("retry.count"))
        assertFalse(result.trace.toString().contains("synthetic rate-limit contract"))
    }
}
