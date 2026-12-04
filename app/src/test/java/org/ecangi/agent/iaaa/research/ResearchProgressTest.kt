package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.AgentAnswer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.spec.SecretKeySpec

class ResearchProgressTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun completedReportRemainsAvailableAtExhaustedBudgetAndOnlyExactTurnCanAcknowledge() = runBlocking {
        val dir = folder.newFolder()
        DeviceKey.resetForTests()
        DeviceKey.override = { SecretKeySpec(ByteArray(32) { 23 }, "AES") }
        try {
            fun handle(turn: String) = ResearchCheckpoint.forTurn(dir, "session", turn, false)!!
            val first = ResearchProgress.Work("", null, 1, 1)
            val checkpoint = handle("turn")
            val p = ResearchProgress(checkpoint, "question", first)
            repeat(ResearchProgress.MAX_MODEL) { p.debit(model = true) }
            assertFalse(checkpoint.markDelivered()) // a live checkpoint cannot be acknowledged as a result
            p.queue.clear()
            val answer = AgentAnswer("the completed synthetic research report", emptyList(), ResearchProgress.MAX_MODEL)
            p.finish(answer)
            assertTrue(handle("turn").hasSaved())
            assertFalse(handle("different turn").markDelivered())
            assertEquals(answer, ResearchProgress(handle("turn"), "question", first).completedReport())
            assertTrue(handle("turn").markDelivered())
            assertFalse(handle("turn").hasSaved())
        } finally { DeviceKey.override = null; DeviceKey.resetForTests() }
    }

    @Test fun consumedBudgetsAreNeverRefundedAcrossFreshProgressInstances() {
        val dir = folder.newFolder()
        DeviceKey.resetForTests()
        DeviceKey.override = { SecretKeySpec(ByteArray(32) { 22 }, "AES") }
        try {
            val initial = ResearchProgress.Work("", null, 1, 1)
            fun disk() = ResearchCheckpoint.forTurn(dir, "session", "turn", false)!!
            repeat(ResearchProgress.MAX_WEB) { ResearchProgress(disk(), "question", initial).debit(model = false) }
            val stillExhausted = ResearchProgress(disk(), "question", initial)
            assertEquals(ResearchProgress.MAX_WEB, stillExhausted.webUsed)
            assertThrows(ResearchProgress.LimitReached::class.java) { stillExhausted.debit(model = false) }
            repeat(ResearchProgress.MAX_MODEL) { ResearchProgress(disk(), "question", initial).debit(model = true) }
            val noMore = ResearchProgress(disk(), "question", initial)
            assertEquals(ResearchProgress.MAX_MODEL, noMore.modelUsed)
            assertThrows(ResearchProgress.LimitReached::class.java) { noMore.debit(model = true) }
            assertFalse(disk().hasSaved()) // not an actionable resume
        } finally { DeviceKey.override = null; DeviceKey.resetForTests() }
    }
}
