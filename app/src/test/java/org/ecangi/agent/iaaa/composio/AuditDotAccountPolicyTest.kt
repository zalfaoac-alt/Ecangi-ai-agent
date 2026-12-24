package org.ecangi.agent.iaaa.composio

import android.content.SharedPreferences
import org.ecangi.agent.iaaa.deepmemory.FakePreferences
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

/** Independent audit: interrupted policy persistence must not expose excluded mailboxes. Synthetic accounts only. */
class AuditDotAccountPolicyTest {
    private val account = checkNotNull(DirectGmailAccount.of("audit-owner@example.test", "abcdefghijklmnop"))
    private fun policy(excluded: Boolean, kind: String) = JSONObject().put(account.id,
        JSONObject().put("t", "gmail").put("l", "synthetic").put("a", "").put("k", kind).put("x", excluded)).toString()
    private fun prefs(text: String) = FakePreferences(mutableMapOf("rules" to text))
    private fun assertExcluded() {
        val box = FakeMailbox()
        val direct = DirectGmail(account, box)
        assertTrue("excluded account must not be offered",
            runCatching { direct.reviewed(GmailReadSummary.SLUG) }.isFailure)
        val send = JSONObject().put("recipient_email", "audit-recipient@example.test")
            .put("subject", "synthetic").put("body", "synthetic")
        assertTrue(runCatching { direct.execute(GmailWriteIntent.SEND_SLUG, send) {} }.isFailure)
        assertTrue(box.log.isEmpty())
        assertNull(box.sent)
    }

    @After fun clean() = AccountRules.use(AccountRulesStore(FakePreferences(), FakePreferences()))

    @Test fun validDivergentCopiesNeverReopenAnExcludedAccount() {
        val first = prefs(policy(false, "PERSONAL"))
        val second = prefs(policy(true, "WORK"))
        AccountRules.use(AccountRulesStore(first, second))
        assertExcluded()
    }

    @Test fun failedPrimaryCommitDoesNotUndoExclusionAfterRestart() {
        val before = policy(false, "PERSONAL")
        val firstMemory = prefs(before)
        val first = object : SharedPreferences by firstMemory {
            override fun edit(): SharedPreferences.Editor {
                val delegate = firstMemory.edit()
                return object : SharedPreferences.Editor by delegate {
                    override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                        delegate.putString(key, value)
                        return this
                    }
                    override fun commit(): Boolean = false
                }
            }
        }
        val second = prefs(before)
        AccountRules.use(AccountRulesStore(first, second))
        runCatching { AccountRules.update(account.id) { it.copy(excluded = true, kind = AccountRules.Kind.WORK) } }
        // Primary did not reach disk; secondary may hold the owner's new restrictive policy.
        AccountRules.use(AccountRulesStore(prefs(before), second))
        assertExcluded()
    }
}
