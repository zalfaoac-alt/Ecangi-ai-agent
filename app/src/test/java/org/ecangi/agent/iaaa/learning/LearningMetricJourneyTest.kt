package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.ExecutionOutcomeGuard
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.KeyWrap
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

/** Native receipt -> learning outcome -> sealed store -> reopen -> repeated restore. */
class LearningMetricJourneyTest {
    @get:Rule val dir = TemporaryFolder()
    @Test fun aPartialReceiptCannotBecomeASuccessThroughSealingAndRepeatedMerge() {
        val previous = DeviceKey.override
        val key = KeyWrap.newKey()
        DeviceKey.override = { key }
        try {
            val partial = ToolExecutionRecord("partial","save_to_file",true,
                """{"saved":true,"filename":"synthetic.txt","bytes":5,"readBack":false}""")
            val verified = ToolExecutionRecord("verified","remember",true,
                """{"status":"saved","id":"synthetic"}""")
            val partialVerdict = ExecutionOutcomeGuard.verdict(partial)
            val verifiedVerdict = ExecutionOutcomeGuard.verdict(verified)
            assertEquals(StepVerifier.Status.PARTIAL, partialVerdict.status)
            assertEquals(StepVerifier.Status.VERIFIED, verifiedVerdict.status)
            val day = LocalDate.of(2026,12,29)
            val outcomes = ExperienceObserver.outcomes(listOf(partial.copy(actionVerdict = partialVerdict),
                verified.copy(actionVerdict = verifiedVerdict)))
            val observation = Observation(day, DayPart.NIGHT, outcomes)
            val file = File(dir.root,"first.json")
            assertTrue(ExperienceStore(file).absorb(listOf(observation, observation)))
            assertTrue(MemoryCrypto.isSealed(file.readBytes()))
            val source = ExperienceStore(file).load()
            assertNull(source.days.getValue(day).tools["save_to_file"])
            assertEquals(Tally(worked = 1), source.days.getValue(day).tools["remember"])
            val restored = ExperienceStore(File(dir.root,"restored.json"))
            restored.mergeFrom(source)
            restored.mergeFrom(source)
            assertEquals(source, restored.load())
            val again = ExperienceStore(File(dir.root,"restored.json")).load()
            assertEquals(Tally(worked = 1), again.days.getValue(day).tools["remember"])
            assertNull(again.days.getValue(day).tools["save_to_file"])
        } finally { DeviceKey.override = previous }
    }
}
