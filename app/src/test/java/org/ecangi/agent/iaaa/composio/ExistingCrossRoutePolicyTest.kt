package org.ecangi.agent.iaaa.composio
import org.ecangi.agent.iaaa.deepmemory.FakePreferences
import org.junit.After
import org.junit.Test
import org.junit.Assert.assertTrue
class ExistingCrossRoutePolicyTest {
  private class Saved(val text:String):AccountRules.Persistence {
    override fun read()=text
    override fun spare()=text
    override fun write(text:String)=Unit
  }
  /** Added when merged: the rules are shared, and later tests of this package would run on these. */
  @After fun clean()=AccountRules.use(AccountRulesStore(FakePreferences(), FakePreferences()))
  @Test fun existingExcludedComposioMailboxMustNotBeSilentlyReopenedByKnownDirectRouteAfterUpgrade(){
    val rules=mapOf("ca_legacy" to AccountRules.Rule("gmail", "same synthetic mailbox",
       kind=AccountRules.Kind.WORK, excluded=true),
       "ca_direct_legacy" to AccountRules.Rule("gmail", "same synthetic mailbox"))
    AccountRules.use(Saved(AccountRulesText.encode(rules)))
    val offered=AccountRules.visible("gmail",
      listOf(ComposioClient.Account("ca_direct_legacy","same synthetic mailbox")))
    assertTrue("already linked direct route remained visible despite prior exclusion on other route",offered.isEmpty())
  }
  @Test fun existingWorkComposioMailboxMustNotBeSilentlyReadByKnownDirectRouteAfterUpgrade(){
    val rules=mapOf("ca_legacy" to AccountRules.Rule("gmail", "same synthetic mailbox", kind=AccountRules.Kind.WORK),
       "ca_direct_legacy" to AccountRules.Rule("gmail", "same synthetic mailbox"))
    AccountRules.use(Saved(AccountRulesText.encode(rules)))
    AccountRules.visible("gmail",listOf(ComposioClient.Account("ca_direct_legacy","same synthetic mailbox")))
    assertTrue("already linked direct route bypasses prior work requirement",
      AccountRules.needsApproval("ca_direct_legacy"))
  }
}
