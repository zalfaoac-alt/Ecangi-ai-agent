package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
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

    /** Storage that hangs must not take his Stop with it. */
    @Test fun aWriteThatHangsDoesNotHoldStopForEver() {
        switch(true)
        val inside = CountDownLatch(1)
        val leave = CountDownLatch(1)
        val hung = thread { LearningPermit.write { inside.countDown(); leave.await() } }
        inside.await()
        ScreenPolicy.stopAll(byOwner = true)
        assertTrue("returned while the write still hangs", hung.isAlive && ScreenPolicy.stopped.get())
        leave.countDown()
        hung.join()
    }

    /** The permit belongs to the request: taken before its tools run, handed to the observer at the end. */
    @Test fun aChatTurnTakesItsPermitBeforeAnyToolRuns() {
        val source = File("src/main/java/org/ecangi/agent/cleanv2/ChatTurn.kt").readText()
        val taken = source.indexOf("LearningPermit.of(registry)")
        assertTrue(taken in 0 until source.indexOf("NativeToolOrchestrator("))
        assertTrue(source.contains("ExperienceObserver.observed(context, answer, permit = learning)"))
    }
}
