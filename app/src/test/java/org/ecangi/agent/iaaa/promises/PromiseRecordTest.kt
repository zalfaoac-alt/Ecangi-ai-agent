package org.ecangi.agent.iaaa.promises

import org.junit.Assert.assertEquals
import org.junit.Test

class PromiseRecordTest {
    @Test fun newCommitmentIsOpenAndMayHaveNoDueDate() {
        val record = PromiseRecord("fixture", PromiseKind.OWED_BY_OWNER, "Dana", "dana@example.test",
            "Send the draft", null, "thread_1", "message_1", "I will send the draft.", 1)
        assertEquals(PromiseStatus.OPEN, record.status)
        assertEquals(null, record.due)
    }
}
