package org.ecangi.agent.iaaa.composio

import okhttp3.OkHttpClient
import org.ecangi.agent.iaaa.StorageRecovery
import org.ecangi.agent.iaaa.deepmemory.FakePreferences
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

/** GPT finding on 11c43c7a: choices that cannot be read were taken for "no choices" and written over. */
class AccountRulesDamageTest {
    private val first = FakePreferences()
    private val second = FakePreferences()
    private val home = ComposioClient.Account("ca_1", "me@home.test")
    private val work = ComposioClient.Account("ca_2", "me@work.test")

    private fun restart() = AccountRules.use(AccountRulesStore(first, second))
    private fun damage(vararg copies: FakePreferences) = copies.forEach {
        val text = checkNotNull(it.getString("rules", null))
        it.edit().putString("rules", text.dropLast(9)).apply()
    }

    @Before fun chosen() {
        StorageRecovery.takeNotes()
        restart()
        AccountRules.visible("gmail", listOf(home, work))
        AccountRules.update("ca_1") { it.copy(excluded = true) }
        AccountRules.update("ca_2") { it.copy(kind = AccountRules.Kind.WORK) }
    }

    @After fun clean() {
        StorageRecovery.takeNotes()
        AccountRules.use(AccountRulesStore(FakePreferences(), FakePreferences()))
    }

    private fun offered() = AccountRules.visible("gmail", listOf(home, work)).map { it.id }

    @Test fun oneDamagedOrMissingCopyChangesNothingAndIsRepaired() {
        listOf(first, second).forEach { broken ->
            damage(broken)
            restart()
            assertEquals(listOf("ca_2"), offered())
            assertTrue(AccountRules.needsApproval("ca_2"))
            assertEquals(first.getString("rules", null), second.getString("rules", null))
            broken.edit().clear().apply()
            restart()
            assertEquals(listOf("ca_2"), offered())
        }
        assertTrue(StorageRecovery.takeNotes().isEmpty())
    }

    @Test fun whenTheCopiesDifferTheStricterChoiceHoldsAndBothTextsAreKept() {
        val open = """{"ca_1":{"t":"gmail","l":"x","a":"Home","k":"PERSONAL","x":false},""" +
            """"ca_9":{"k":"PERSONAL","x":false}}"""
        val closed = second.getString("rules", null)
        first.edit().putString("rules", open).apply()
        restart()
        assertEquals(listOf("ca_2"), offered())
        assertTrue(AccountRules.needsApproval("ca_2"))
        assertEquals("Home", AccountRules.all().getValue("ca_1").alias)
        assertTrue("ca_9" in AccountRules.all())
        assertEquals(open, first.getString("before", null))
        assertEquals(closed, second.getString("before", null))
        assertEquals(1, StorageRecovery.takeNotes().size)
    }

    /** E10-C (Dot's audit): choices of an earlier build; what he lifted himself stays lifted after a restart. */
    @Test fun olderChoicesOnTwoRoutesAreJoinedOnceAndHisOwnLiftStays() {
        val old = """{"ca_1":{"t":"gmail","k":"WORK","x":true},"ca_direct_9":{"t":"gmail","k":"PERSONAL","x":false}}"""
        listOf(first, second).forEach { it.edit().clear().putString("rules", old).apply() }
        restart()
        assertTrue(AccountRules.excluded("ca_direct_9"))
        assertTrue(AccountRules.needsApproval("ca_direct_9"))
        assertEquals("the old text is kept", old, first.getString("before", null))
        assertEquals(1, StorageRecovery.takeNotes().size)
        restart()
        assertTrue(AccountRules.excluded("ca_direct_9"))
        assertTrue("said once", StorageRecovery.takeNotes().isEmpty())
        AccountRules.update("ca_direct_9") { it.copy(excluded = false, kind = AccountRules.Kind.PERSONAL) }
        restart()
        assertFalse(AccountRules.excluded("ca_direct_9"))
        assertFalse(AccountRules.needsApproval("ca_direct_9"))
        assertTrue(AccountRules.excluded("ca_1"))
        AccountRules.update("ca_1") { it.copy(excluded = false) }
        AccountRules.update("ca_1") { it.copy(excluded = true) }
        restart()
        assertTrue("a new exclusion holds on both again", AccountRules.excluded("ca_direct_9"))
    }

    /** E10-D (Dot's audit): the closed route is written to both copies; an account without a limit stays. */
    @Test fun aLiftOneCopyCannotConfirmEndsForGoodAndOnlyWhereALimitHolds() {
        val lifted = """{"ca_1":{"t":"gmail","k":"WORK","x":true},
            "ca_direct_9":{"t":"gmail","k":"PERSONAL","x":false,"o":true},
            "ca_5":{"t":"slack","k":"PERSONAL","x":false,"o":true}}"""
        first.edit().clear().putString("rules", lifted).apply()
        second.edit().clear().putString("rules", "{broken").apply()
        restart()
        assertTrue(AccountRules.excluded("ca_direct_9"))
        assertFalse(AccountRules.excluded("ca_5"))
        assertFalse(AccountRules.needsApproval("ca_5"))
        StorageRecovery.takeNotes()
        assertEquals(first.getString("rules", null), second.getString("rules", null))
        restart()
        assertTrue("both copies carry the limit now", AccountRules.excluded("ca_direct_9"))
        assertTrue("said once", StorageRecovery.takeNotes().isEmpty())
        first.edit().clear().putString("rules", """{"ca_5":{"t":"slack","k":"PERSONAL","x":false,"o":true}}""").apply()
        second.edit().clear().apply()
        restart()
        assertFalse(AccountRules.excluded("ca_5"))
        assertTrue("nothing changed for him, nothing is said", StorageRecovery.takeNotes().isEmpty())
    }

    @Test fun aChoiceThatDidNotReachTheDiskIsSaid() {
        var full = true
        AccountRules.use(object : AccountRules.Persistence by AccountRulesStore(first, second) {
            override fun flush() = !full
        })
        assertFalse(AccountRules.update("ca_2") { it.copy(excluded = true) })
        assertFalse("a new name does not hide it", AccountRules.update("ca_2") { it.copy(alias = "Office") })
        assertTrue("it holds now all the same", AccountRules.excluded("ca_2"))
        full = false
        assertTrue(AccountRules.update("ca_2") { it.copy(kind = AccountRules.Kind.PERSONAL) })
    }

    @Test fun theLastStepAsksForTheChoiceOfThisMoment() {
        assertThrows(ComposioFailure::class.java) { AccountRules.recheck("ca_1") }
        AccountRules.recheck("ca_2")
        val silent = assertThrows(ComposioFailure::class.java) { AccountRules.recheck("ca_2", approved = false) }
        assertEquals("certain: nothing was sent", "blocked", silent.outcome)
        AccountRules.recheck("ca_7", approved = false)
    }

    @Test fun withoutAReadableCopyEveryAccountStaysClosedUntilHeAllowsIt() {
        damage(first, second)
        val kept = first.getString("rules", null)
        restart()
        assertTrue(AccountRules.needsApproval("ca_2"))
        assertTrue(offered().isEmpty())
        assertEquals("the damaged text is kept", kept, first.getString("lost", null))
        assertEquals(1, StorageRecovery.takeNotes().size)
        restart()
        assertTrue("also after a restart", offered().isEmpty())
        AccountRules.update("ca_2") { it.copy(excluded = false) }
        restart()
        assertEquals(listOf("ca_2"), offered())
        assertTrue("still asks him every time", AccountRules.needsApproval("ca_2"))
        val other = ComposioClient.Account("ca_3", "x@y.test")
        assertTrue("his choice for this one is unknown", AccountRules.visible("gmail", listOf(other)).isEmpty())
    }

    @Test fun aPhoneWithoutChoicesIsNotADamagedOne() {
        AccountRules.use(AccountRulesStore(FakePreferences(), FakePreferences()))
        assertEquals(listOf("ca_1", "ca_2"), offered())
        assertFalse(AccountRules.needsApproval("ca_2"))
        assertTrue(StorageRecovery.takeNotes().isEmpty())
    }

    @Test fun afterDamageNothingReachesTheMailboxOnEitherRoute() {
        val account = checkNotNull(DirectGmailAccount.of("owner@gmail.com", "abcdefghijklmnop"))
        val box = FakeMailbox()
        val direct = DirectGmail(account, box)
        AccountRules.update("ca_1") { it.copy(excluded = false) }
        val before = direct.reviewed(GmailWriteIntent.SEND_SLUG)
        AccountRules.update(account.id) { it.copy(excluded = true) }
        damage(first, second)
        restart()
        val send = JSONObject().put("recipient_email", "a@b.test").put("subject", "s").put("body", "b")
        val sessions = object : ComposioSessionStore {
            override fun read(): String? = null
            override fun write(id: String?) = Unit
        }
        val dead = OkHttpClient.Builder().addInterceptor { throw IOException("down") }.build()
        val client = FailoverGmailClient({ "synthetic-key" }, sessions, direct, dead) { 0L }
        assertThrows(ComposioFailure::class.java) { direct.execute(GmailReadSummary.SLUG, JSONObject()) {} }
        assertThrows(ComposioFailure::class.java) { direct.execute(before.slug, send) {} }
        assertThrows(ComposioFailure::class.java) { client.execute(before, account.id, send) }
        assertThrows(ComposioFailure::class.java) { client.review(GmailWriteIntent.SEND_SLUG) }
        assertTrue(box.log.isEmpty())
        assertNull(box.sent)
    }
}
