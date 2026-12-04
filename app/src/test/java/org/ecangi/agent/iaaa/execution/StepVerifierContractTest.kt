package org.ecangi.agent.iaaa.execution

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Corrective register B02 (one result contract) and B03 (an unverified step says what its check required). */
class StepVerifierContractTest {
    @Test fun aToolErrorCarriesItsKind() {
        val v = StepVerifier.verify("web_search", false, "")
        assertEquals(StepVerifier.Failure.TOOL_ERROR, v.failure)
        assertTrue(!v.ok)
    }

    @Test fun anEmptyAndARefusedResultAreNamedAsSuch() {
        assertEquals(StepVerifier.Failure.EMPTY, StepVerifier.verify("web_search", true, "").failure)
    }

    @Test fun aVerifiedResultNamesTheRecordItCreated() {
        val v = StepVerifier.verify("remind_at", true, """{"id":"r-42"}""")
        assertTrue(v.verified)
        assertEquals("id=r-42", v.evidence)
        assertNull(v.failure)
    }

    @Test fun aPartialResultReportsWhatWasDoneOfWhatWasAsked() {
        val v = StepVerifier.verify("photos_copy", true, """{"requested":5,"copied":2}""")
        assertEquals(StepVerifier.Status.PARTIAL, v.status)
        assertEquals(StepVerifier.Failure.PARTIAL, v.failure)
        assertEquals(5, v.requested); assertEquals(2, v.done)
    }

    @Test fun nothingDoneIsAFailureWithItsCounts() {
        val v = StepVerifier.verify("photos_copy", true, """{"requested":3,"copied":0}""")
        assertEquals(StepVerifier.Failure.NOTHING_DONE, v.failure)
        assertEquals(3, v.requested)
    }

    @Test fun anUnverifiedStepShowsItsCheckInTheReport() {
        val step = ExecutionStore.Step("s1", "Call Ahmed", "dial", "{}", "the call connected", state = ExecutionStore.StepState.EXECUTED)
        val task = ExecutionStore.Task("t", "goal", "owner", TaskMachine.State.COMPLETED, listOf(step))
        val report = StepVerifier.report(task)
        assertTrue(report.contains("الشرط: the call connected"))
    }

    /** Audit B02: one meaning of success. Unproven and partial results are not successes anywhere. */
    @Test fun onlyAVerifiedResultCountsAsSuccess() {
        assertTrue(StepVerifier.succeeded(StepVerifier.Verdict(StepVerifier.Status.VERIFIED, "proved")))
        assertFalse(StepVerifier.succeeded(StepVerifier.Verdict(StepVerifier.Status.EXECUTED, "ran, unproven")))
        assertFalse(StepVerifier.succeeded(StepVerifier.Verdict(StepVerifier.Status.PARTIAL, "half done")))
        assertFalse(StepVerifier.succeeded(StepVerifier.Verdict(StepVerifier.Status.FAILED, "failed")))
    }

    /** Audit B03: a plan with one failed step is never proven, even when another step was verified. */
    @Test fun aFailedStepBlocksProofOfThePlan() {
        val proved = ExecutionStore.Step("a", "read", "web_search", "{}", StepCheckPolicy.SEARCH, state = ExecutionStore.StepState.DONE, verified = true, output = """{"results":[{"url":"https://example.org/proof"}]}""")
        val failed = ExecutionStore.Step("b", "save", "save_to_file", "{}", "works", state = ExecutionStore.StepState.FAILED)
        val plan = ExecutionStore.Task("t", "goal", "", TaskMachine.State.RUNNING, listOf(proved, failed))
        assertFalse(StepVerifier.allVerified(plan))
        assertTrue(StepVerifier.allVerified(plan.copy(steps = listOf(proved))))
    }

    /** Audit (voice): a saved task is reported as recorded, not as failed; no id means nothing was recorded. */
    @Test fun aSavedTaskIsProvenByItsIdAndAMissingIdIsNot() {
        assertTrue(StepVerifier.verify("task_start", true, "{\"taskId\":\"t1\",\"state\":\"QUEUED\"}").verified)
        assertFalse(StepVerifier.verify("task_start", true, "{\"state\":\"QUEUED\"}").verified)
    }

    /** Audit B02: the verdict says whether a failure may be retried; a refusal or a stop is never retried. */
    @Test fun theVerdictSaysWhetherAFailureMayBeRetried() {
        assertTrue(StepVerifier.verify("web_search", false, "SocketTimeoutException: timeout").retryable)
        assertFalse(StepVerifier.verify("save_to_file", false, "APPROVAL_REQUIRED_OR_DENIED").retryable)
        assertFalse(StepVerifier.verify("web_search", true, "").retryable)
    }

    /** Audit B01: the summary a saved voice task returns is exactly what the verifier accepts as recorded. */
    @Test fun theSummaryOfASavedTaskIsAcceptedAsRecorded() {
        val saved = ExecutionStore.Task("t9", "goal", "owner", TaskMachine.State.QUEUED,
            listOf(ExecutionStore.Step("s", "read", "web_search", "{}", "works")))
        assertTrue(StepVerifier.verify("task_start", true, ExecutionModule.summary(saved)).verified)
    }

    /** Audit B02: one contract says whether a failed step may be tried again, and a refusal is never retried. */
    @Test fun aTimeoutIsRetryableAndAnApprovalRefusalIsNot() {
        assertTrue(StepVerifier.verify("web_search", false, "connection reset").retryable)
        assertFalse(StepVerifier.verify("web_search", false, "PERMISSION_DENIED").retryable)
    }
}
