package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.composio.AccountRules
import org.ecangi.agent.iaaa.composio.AccountRules.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentMailboxesTest {
    @Test fun excludedAndWorkMailboxesAreNeverReadAlone() {
        val rules = mapOf("home" to Rule("gmail"), "second" to Rule("GMAIL"), "off" to Rule("gmail", excluded = true),
            "office" to Rule("gmail", kind = AccountRules.Kind.WORK), "drive" to Rule("googledrive"))
        assertEquals(listOf("home", "second"), CommitmentMailboxes.readable(rules))
        assertTrue(CommitmentMailboxes.readable(mapOf("off" to Rule("gmail", excluded = true))).isEmpty())
        assertEquals("the connector's only account", listOf(null), CommitmentMailboxes.readable(emptyMap()))
    }
}
