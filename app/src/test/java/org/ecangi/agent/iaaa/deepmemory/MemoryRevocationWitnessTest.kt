package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Independent timing controls: no phone data, no model, no external network. */
class MemoryRevocationWitnessTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var phone: FakePhone
    @Before fun start() { phone=FakePhone(tmp.root); phone.start() }
    @After fun stop() { FakePhone.stop() }

    @Test fun revokedLearningDoesNotResumeJustBecauseMemoryWasReenabled() = runBlocking {
        val reply=CompletableDeferred<String>()
        val work=async(start=CoroutineStart.UNDISPATCHED) {
            MemorySwitch.whileOn({ !MemorySwitch.off(phone) }) { reply.await() }
        }
        MemorySwitch.set(phone,true); assertTrue(MemorySwitch.off(phone))
        MemorySwitch.set(phone,false); assertFalse(MemorySwitch.off(phone))
        reply.complete("synthetic delayed answer")
        assertEquals("A revoked permit is not resurrected by re-enabling",null,work.await())
        assertEquals("fresh",MemorySwitch.whileOn({ !MemorySwitch.off(phone) }) { "fresh" })
    }

    @Test fun queuedLocalLearningMustRecheckRevocationAtTheWriteFence() = runBlocking {
        val entered=CompletableDeferred<Unit>(); val release=CompletableDeferred<Unit>()
        val blocker=async(start=CoroutineStart.UNDISPATCHED) {
            MemoryBackup.changeMemory(phone,Unit) { entered.complete(Unit); release.await() }
        }
        entered.await()
        assertFalse(MemorySwitch.off(phone))
        val learning=async(start=CoroutineStart.UNDISPATCHED) { DeepMemory.rememberWords(phone,"My name is Fixture") }
        assertFalse("learner must be queued behind another memory change",learning.isCompleted)
        MemorySwitch.set(phone,true)
        release.complete(Unit); blocker.await(); learning.await()
        val found=DeepMemory.facts(phone).all().any { it.text.contains("Fixture",ignoreCase=true) }
        assertFalse("An in-flight memory write may not save a fact after explicit revocation",found)
    }

    @Test fun ordinaryLearningWhileEnabledStillSavesOwnerFact() = runBlocking {
        assertFalse(MemorySwitch.off(phone))
        DeepMemory.rememberWords(phone,"My name is Fixture")
        val current=DeepMemory.facts(phone)
        println("CONTROL facts="+current.all().map{it.text}+" health="+MemoryWriteHealth.problems()
            .keys+" damaged="+current.damaged+" refused="+current.refused)
        assertTrue(current.all().any { it.text.contains("Fixture",ignoreCase=true) })
    }

    @Test fun aFreshPermitMayLearnAfterReenableButAnOldPermitCannot() = runBlocking {
        val old = MemorySwitch.permit(phone)
        assertTrue(old.holds())
        MemorySwitch.set(phone,true)
        DeepMemory.rememberWords(phone,"My name is RevokedFixture")
        assertFalse(DeepMemory.facts(phone).all().any { it.text.contains("RevokedFixture",ignoreCase=true) })
        MemorySwitch.set(phone,false)
        assertFalse(old.holds())
        assertTrue(MemorySwitch.permit(phone).holds())
        DeepMemory.rememberWords(phone,"My name is Fixture")
        assertTrue(DeepMemory.facts(phone).all().any { it.text.contains("Fixture",ignoreCase=true) })
    }

}
