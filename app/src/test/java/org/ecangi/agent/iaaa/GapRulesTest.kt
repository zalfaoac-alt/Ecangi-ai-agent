package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.ecangi.agent.iaaa.execution.TaskMachine
import org.ecangi.agent.iaaa.photos.PhotoMoveReceipt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GapRulesTest {
    @Test fun onlyAQueuedTaskIsRunnable() {
        assertTrue(TaskMachine.runnable(TaskMachine.State.QUEUED))
        TaskMachine.State.values().filter { it != TaskMachine.State.QUEUED }
            .forEach { assertFalse(it.name, TaskMachine.runnable(it)) }
    }

    @Test fun aBatchCountsEachOutcomeSeparately() {
        val items = listOf(
            PhotoMoveReceipt.Item.MOVED, PhotoMoveReceipt.Item.MOVED,
            PhotoMoveReceipt.Item.ALREADY_THERE, PhotoMoveReceipt.Item.UNCONFIRMED
        )
        assertEquals(PhotoMoveReceipt.Batch(4, 2, 1, 1), PhotoMoveReceipt.batch(items))
        assertEquals(PhotoMoveReceipt.Batch(0, 0, 0, 0), PhotoMoveReceipt.batch(emptyList()))
    }

    @Test fun jsonLookingTextIsRecognisedAndPlainTextIsNot() {
        assertTrue(AnswerEnvelopeParser.looksLikeJson("  {\"answer\":\"x\"}"))
        assertTrue(AnswerEnvelopeParser.looksLikeJson("[1,2]"))
        assertTrue(AnswerEnvelopeParser.looksLikeJson("```json\n{}\n```"))
        assertFalse(AnswerEnvelopeParser.looksLikeJson("The answer is 4."))
    }
}
