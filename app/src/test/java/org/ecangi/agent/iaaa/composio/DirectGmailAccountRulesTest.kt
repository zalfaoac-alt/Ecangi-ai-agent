package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test

/** The mailbox Eagle reaches directly obeys the owner's account choices exactly like a Composio account. */
class DirectGmailAccountRulesTest {
    private class Memory : AccountRules.Persistence {
        var text: String? = null
        override fun read() = text
        override fun write(text: String) { this.text = text }
    }

    private val account = checkNotNull(DirectGmailAccount.of("owner@gmail.com", "abcdefghijklmnop"))
    private val gmail = DirectGmail(account, FakeMailbox())

    @Before fun fresh() = AccountRules.use(Memory())
    /** The rules are process-wide: leave them empty so no other test meets this one's exclusion. */
    @After fun clean() = AccountRules.use(Memory())

    @Test fun theDirectMailboxIsRecordedSoHeCanNameItAndMarkItAsWork() {
        gmail.reviewed(GmailReadSummary.SLUG)
        assertTrue(AccountRules.all().containsKey(account.id))
        AccountRules.update(account.id) { it.copy(alias = "Home", kind = AccountRules.Kind.WORK) }
        assertEquals("Home", gmail.reviewed(GmailReadSummary.SLUG).accounts.single().label)
        assertTrue(AccountRules.needsApproval(account.id))
    }

    @Test fun anExcludedDirectMailboxIsNeverReviewedForAnyAction() {
        gmail.reviewed(GmailReadSummary.SLUG)
        AccountRules.update(account.id) { it.copy(excluded = true) }
        listOf(GmailReadSummary.SLUG, GmailWriteIntent.SEND_SLUG).forEach { slug ->
            val failure = assertThrows(ComposioFailure::class.java) { gmail.reviewed(slug) }
            assertEquals(ComposioError.NOT_FOUND, failure.code)
        }
        assertFalse(AccountRules.all().getValue(account.id).alias.isNotEmpty())
    }
}
