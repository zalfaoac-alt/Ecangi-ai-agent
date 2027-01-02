package org.ecangi.agent.iaaa.composio
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.deepmemory.FakePreferences
import org.junit.Before
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
class IndependentIdentityRound06 {
 private val fake="abcdefghijklmnop" // fictional, not connected
 private val sealed = mutableMapOf<String, FakePreferences>()
 @Before fun useSyntheticStorage(){GroqKeyStore.testStorage = { name -> sealed.getOrPut(name) { FakePreferences() } }}
 @After fun stopSyntheticStorage(){GroqKeyStore.testStorage = null}
 private fun ctx()=FakePhone(Files.createTempDirectory("r06").toFile())
 @Test fun staleDirectDisconnectMustNotRemoveDifferentCurrentAccount(){
   val c=ctx();val store=DirectGmailAccount.Store(c)
   val a=DirectGmailAccount.of("first@example.invalid",fake)!!
   val b=DirectGmailAccount.of("second@example.invalid",fake)!!
   store.save(a);val shown=a.id;store.save(b)
   val result=runCatching{ComposioKey(c).disconnect(shown)}
   val current=store.read()
   println("stale approved account differs current; " +
       "disconnect=${result.getOrNull()} currentAccountKept=${current?.id==b.id}")
   assertEquals("Stale consent must not disconnect a different account",b.id,current?.id)
 }
 @Test fun emailDomainCaseMustNotEscapeExcludedRule() {
   val c=ctx();AccountRules.install(c)
   val a=DirectGmailAccount.of("fiction@example.invalid",fake)!!
   val b=DirectGmailAccount.of("fiction@EXAMPLE.INVALID",fake)!!
   AccountRules.visible("gmail",listOf(ComposioClient.Account(a.id,a.address)))
   assertTrue(AccountRules.update(a.id){it.copy(excluded=true,kind=AccountRules.Kind.WORK)})
   assertTrue(AccountRules.excluded(a.id))
   AccountRules.install(c)
   val offered=AccountRules.visible("gmail",listOf(ComposioClient.Account(b.id,b.address)))
   println("domain-only case change " +
       "identityEqual=${a.id==b.id} excluded=${AccountRules.excluded(b.id)} offered=${offered.size}")
   assertTrue("Domain casing does not designate a new mailbox",AccountRules.excluded(b.id)&&offered.isEmpty())
 }
 @Test fun nonexistentRuleUpdateCannotReportSuccess() {
   val c=ctx();AccountRules.install(c)
   val result=AccountRules.update("ca_synthetic_unseen"){it.copy(excluded=true)}
   println("unknown account restriction result=$result " +
       "present=${AccountRules.all().containsKey("ca_synthetic_unseen")}")
   assertFalse("An update that does not establish restriction cannot report success",result)
 }
 @Test fun controlCurrentDisconnectAndKnownRestriction() {
   val c=ctx();val store=DirectGmailAccount.Store(c);val a=DirectGmailAccount.of("first@example.invalid",fake)!!
   store.save(a);assertNotNull(store.read())
   assertEquals(ComposioAccounts.End.GONE_APP_NOT_CONFIRMED,ComposioKey(c).disconnect(a.id))
   assertNull(store.read())
   AccountRules.visible("gmail",listOf(ComposioClient.Account("ca_synthetic","synthetic")))
   assertTrue(AccountRules.update("ca_synthetic"){it.copy(excluded=true)})
   AccountRules.install(c);assertTrue(AccountRules.excluded("ca_synthetic"))
 }

 @Test fun legacyDomainCasePolicyIsMigratedWithoutConflatingLocalParts(){
   val label="fiction@EXAMPLE.INVALID"
   val old=DirectGmailAccount.legacyIdForLabel(label)!!
   val id=DirectGmailAccount.idForLabel(label)!!
   assertNotEquals(old,id)
   val other=DirectGmailAccount.idForLabel("Fiction@example.invalid")!!
   val strict=AccountRules.Rule("gmail",label,kind=AccountRules.Kind.WORK,excluded=true)
   val neutral=AccountRules.Rule("gmail","fiction@example.invalid")
   val distinct=AccountRules.Rule("gmail","Fiction@example.invalid")
   val migrated=AccountRulesText.canonicalDirect(linkedMapOf(old to strict,id to neutral,other to distinct))
   assertEquals(setOf(id,other),migrated.keys)
   assertTrue(migrated.getValue(id).excluded)
   assertEquals(AccountRules.Kind.WORK,migrated.getValue(id).kind)
   assertFalse(migrated.getValue(other).excluded)
   assertNotEquals(id,other)
 }
}
