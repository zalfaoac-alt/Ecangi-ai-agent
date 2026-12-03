package org.ecangi.agent.iaaa.execution

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Corrective F-S01: a write inside a task follows the same owner-words rule as a chat turn. */
class ExecutionToolsWriteTest {
    @Test fun aSaveNeedsHisWords() {
        assertFalse(ExecutionTools.writeAllowed("save_to_file", "what is the weather", emptyList()))
    }

    @Test fun aSaveWithHisWordsRunsWhenNothingUntrustedWasReadBefore() {
        assertTrue(ExecutionTools.writeAllowed("save_to_file", "احفظ هذا في ملف", emptyList()))
    }

    @Test fun aSaveAfterAnUntrustedReadIsRefused() {
        assertFalse(ExecutionTools.writeAllowed("save_to_file", "save it to a file", listOf("web_search")))
    }

    @Test fun otherToolsAreNotGatedByThisRule() {
        assertTrue(ExecutionTools.writeAllowed("arithmetic", "what is 2+2", emptyList()))
    }

    /** Audit F-S04: an earlier save request must not authorise a later bare "yes" in the same plan. */
    @Test fun aBareConfirmationDoesNotAuthoriseAWriteOnItsOwn() {
        assertFalse(ExecutionTools.writeAllowed("save_to_file", "yes, do it", emptyList()))
    }
}
