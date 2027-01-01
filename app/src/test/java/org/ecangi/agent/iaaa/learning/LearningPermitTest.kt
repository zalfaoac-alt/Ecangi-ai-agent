package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.deepmemory.InMemoryVault
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class LearningPermitTest {
    @get:Rule val tmp = TemporaryFolder()
    private val registry by lazy {
        ModuleRegistry(File(tmp.root, "s.json"), ModuleAuditLog(File(tmp.root, "a.jsonl"))).also {
            it.register(LearningModule())
        }
    }
    private lateinit var listener: (Boolean) -> Unit

    @Before fun start() { ScreenPolicy.resume(byOwner = true); listener = registry.followOwnerStop() }
    @After fun end() { ScreenPolicy.removeStopListener(listener); ScreenPolicy.resume(byOwner = true) }
    private fun switch(on: Boolean) = registry.setEnabled(LearningModule.ID, on)

    @Test fun thereIsNoPermitWithoutARegistryWhileOffOrWhileStopped() {
        assertNull(LearningPermit.of(null))
        assertNull(LearningPermit.of(registry))
        switch(true)
        assertNotNull(LearningPermit.of(registry))
        ScreenPolicy.stopAll(byOwner = true)
        assertNull(LearningPermit.of(registry))
    }

    @Test fun aPermitThatEndedNeverComesBack() {
        switch(true)
        val beforeStop = checkNotNull(LearningPermit.of(registry))
        assertTrue(beforeStop.holds())
        ScreenPolicy.stopAll(byOwner = true)
        assertFalse(beforeStop.holds())
        ScreenPolicy.resume(byOwner = true)
        assertFalse(beforeStop.holds())
        val beforeSwitch = checkNotNull(LearningPermit.of(registry))
        switch(false)
        assertFalse(beforeSwitch.holds())
        switch(true)
        assertFalse(beforeSwitch.holds())
        assertTrue(checkNotNull(LearningPermit.of(registry)).holds())
    }

    /**
     * The last step itself hangs, after it was allowed: Stop and the switch return at once and say that they are not
     * complete, until that step has ended. Checked where a record is a file and where it is a row of the vault.
     */
    private fun returnsUnresolvedWhileTheLastStepHangs(file: File, revoke: () -> Boolean) {
        switch(true)
        SecureJson.write(file, "[1]")
        val permitted = LearningPermit.gate(listOf(checkNotNull(LearningPermit.of(registry))))
        val inside = CountDownLatch(1)
        val leave = CountDownLatch(1)
        val hung = thread {
            SecureJson.writeWhen(file, "[2]") { step -> permitted.commit { inside.countDown(); leave.await(); step() } }
        }
        inside.await()
        val began = System.nanoTime()
        assertFalse("not reported as complete", revoke())
        assertTrue("and never held", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - began) < BOUND_MS)
        assertTrue(LearningPermit.unresolved.value && hung.isAlive)
        assertEquals("[1]", SecureJson.text(file))
        leave.countDown()
        hung.join()
        assertEquals("allowed before he stopped", "[2]", SecureJson.text(file))
        assertFalse("now it is complete", LearningPermit.unresolved.value)
        assertTrue(LearningPermit.settle())
        assertNull("and nothing else can begin", LearningPermit.of(registry))
    }

    /** Storage that hangs must not take his Stop with it. */
    @Test fun aWriteThatHangsDoesNotHoldStopForEver() {
        switch(true)
        val inside = CountDownLatch(1)
        val leave = CountDownLatch(1)
        val gate = LearningPermit.gate(listOf(checkNotNull(LearningPermit.of(registry))))
        val hung = thread { gate.commit { inside.countDown(); leave.await() } }
        inside.await()
        ScreenPolicy.stopAll(byOwner = true)
        assertTrue("returned while the write still hangs", hung.isAlive && ScreenPolicy.stopped.get())
        leave.countDown()
        hung.join()
    }

    /** His real Stop, resume and second Stop, each with a save of its own that hangs. */
    @Test fun resumingDoesNotHideAnUnfinishedSaveAndTheNextStopTellsOfItsOwn() {
        switch(true)
        repeat(2) {
            val inside = CountDownLatch(1)
            val leave = CountDownLatch(1)
            val gate = LearningPermit.gate(listOf(checkNotNull(LearningPermit.of(registry))))
            val hung = thread { gate.commit { inside.countDown(); leave.await() } }
            inside.await()
            assertFalse(stop())
            ScreenPolicy.resume(byOwner = true)
            assertTrue("still true after he resumed", LearningPermit.unresolved.value)
            assertFalse(stop())
            leave.countDown()
            hung.join()
            assertFalse(LearningPermit.unresolved.value)
            ScreenPolicy.resume(byOwner = true)
        }
    }

    private fun stop(): Boolean { ScreenPolicy.stopAll(byOwner = true); return !LearningPermit.unresolved.value }

    @Test fun aHungLastStepLeavesStopUnresolvedAndNeverHolds() {
        returnsUnresolvedWhileTheLastStepHangs(File(tmp.root, ExperienceStore.FILE_NAME), ::stop)
        ScreenPolicy.resume(byOwner = true)
        returnsUnresolvedWhileTheLastStepHangs(File(tmp.root, ExperienceInbox.FILE_NAME)) { switch(false) }
    }

    @Test fun theSameHoldsForARecordOfTheVault() {
        SecureJson.vault = InMemoryVault(tmp.root)
        try {
            val routed = File(tmp.root, "improvement_log.json")
            assertTrue(SecureJson.isRouted(routed))
            returnsUnresolvedWhileTheLastStepHangs(routed, ::stop)
            ScreenPolicy.resume(byOwner = true)
            returnsUnresolvedWhileTheLastStepHangs(routed) { switch(false) }
        } finally { SecureJson.vault = null }
    }

    /** The permit belongs to the request: taken before its tools run, handed to the observer at the end. */
    @Test fun aChatTurnTakesItsPermitBeforeAnyToolRuns() {
        val source = File("src/main/java/org/ecangi/agent/cleanv2/ChatTurn.kt").readText()
        val taken = source.indexOf("LearningPermit.of(registry)")
        assertTrue(taken in 0 until source.indexOf("NativeToolOrchestrator("))
        assertTrue(source.contains("ExperienceObserver.observed(context, answer, permit = learning)"))
    }

    private companion object { const val BOUND_MS = 2_000L }
}
