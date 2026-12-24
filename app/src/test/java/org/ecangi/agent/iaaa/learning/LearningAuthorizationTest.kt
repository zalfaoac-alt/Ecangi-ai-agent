package org.ecangi.agent.iaaa.learning

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * AL-01 (GPT, 2026-12-23): Stop or the switch, between the first check of an observation and its write. The real
 * observer, stores, switch and Stop run here. The sealing key is asked for on every read and write, so a step placed
 * on its first use runs exactly between the check and the write, with no timing involved.
 */
class LearningAuthorizationTest {
    @get:Rule val tmp = TemporaryFolder()
    private val phone by lazy { FakePhone(tmp.root) }
    private val now = LocalDateTime.of(2026, 12, 23, 21, 0)
    private val refusal = AgentAnswer("", listOf(ToolExecutionRecord("1", "dial", false, "DENIED_BY_OWNER")), 1)
    private val countsFile get() = File(phone.filesDir, ExperienceStore.FILE_NAME)
    private val inboxFile get() = File(phone.filesDir, ExperienceInbox.FILE_NAME)
    private val unfinishedRestore get() = File(phone.filesDir, "memory-restore-progress")
    private val shared = ModuleRegistry::class.java.getDeclaredField("shared").apply { isAccessible = true }
    private val before = shared.get(null)
    private lateinit var registry: ModuleRegistry
    private lateinit var listener: (Boolean) -> Unit

    @Before fun start() {
        phone.start()
        ScreenPolicy.resume(byOwner = true)
        registry = ModuleRegistry(File(tmp.root, "modules.json"), ModuleAuditLog(File(tmp.root, "audit.jsonl")))
        registry.register(LearningModule())
        assertTrue(registry.setEnabled(LearningModule.ID, true))
        listener = registry.followOwnerStop()
        shared.set(null, registry)
    }

    @After fun end() {
        ScreenPolicy.removeStopListener(listener)
        ScreenPolicy.resume(byOwner = true)
        shared.set(null, before)
        FakePhone.stop()
    }

    private fun observe() = runBlocking(PhoneIntents.Owner("call Sami")) {
        ExperienceObserver.observed(phone, refusal, now)
    }
    private fun counted() = ExperienceObserver.store(phone).load().days.values.sumOf { it.tools["dial"]?.declined ?: 0 }
    private fun waiting() = ExperienceInbox(inboxFile).load().size

    private fun stop() = ScreenPolicy.stopAll(byOwner = true)
    private fun stopThenResume() { stop(); ScreenPolicy.resume(byOwner = true) }
    private fun switchOff() { registry.setEnabled(LearningModule.ID, false) }
    private fun switchOffThenOn() { switchOff(); registry.setEnabled(LearningModule.ID, true) }
    private fun allOff() { registry.stopAll() }

    /** Runs [step] at the [nth] use of the key from now on, once. */
    private fun atKeyUse(nth: Int, step: () -> Unit) {
        val real = checkNotNull(DeviceKey.override)
        val uses = AtomicInteger()
        DeviceKey.override = {
            if (uses.incrementAndGet() == nth) step()
            real()
        }
    }

    private fun nothingIsCountedWhen(revoke: () -> Unit) {
        observe()
        assertEquals("authorized", 1, counted())
        val committed = countsFile.readBytes()
        atKeyUse(1, revoke)
        observe()
        assertArrayEquals("the committed record is untouched", committed, countsFile.readBytes())
        assertEquals(1, counted())
        assertEquals("and nothing waits to be counted later", 0, waiting())
    }

    @Test fun stopBetweenTheCheckAndTheWriteCountsNothing() = nothingIsCountedWhen(::stop)
    @Test fun stopAndAQuickResumeDoNotReviveIt() = nothingIsCountedWhen(::stopThenResume)
    @Test fun switchingOffBetweenTheCheckAndTheWriteCountsNothing() = nothingIsCountedWhen(::switchOff)
    @Test fun switchingOffAndOnAgainDoesNotReviveIt() = nothingIsCountedWhen(::switchOffThenOn)
    @Test fun stoppingEveryModuleCountsNothing() = nothingIsCountedWhen(::allOff)

    /** Stopped or switched off while its tools ran, resumed before it ended: that request teaches nothing. */
    @Test fun aRequestInterruptedWhileItsToolsRanCountsNothing() {
        for (revoke in listOf(::stopThenResume, ::switchOffThenOn)) {
            val permit = LearningPermit.of(registry)
            revoke()
            runBlocking(PhoneIntents.Owner("call Sami")) {
                ExperienceObserver.observed(phone, refusal, now, permit)
            }
            assertEquals("$revoke", 0, counted())
        }
        observe()
        assertEquals("the next request is his own again", 1, counted())
    }

    @Test fun clearingTheCountsAlsoClearsWhatWaits() {
        unfinishedRestore.writeText("unfinished")
        observe()
        assertTrue(unfinishedRestore.delete())
        ExperienceObserver.forget(phone)
        observe()
        assertEquals("only what came after his order", 1, counted())
    }

    /** While a restore is unfinished an observation goes to the inbox: that is a write too. */
    @Test fun aDeferredObservationNeedsTheSameAuthorization() {
        for (revoke in listOf(::stop, ::stopThenResume, ::switchOff, ::switchOffThenOn)) {
            inboxFile.delete(); File(inboxFile.path + ".prev").delete()
            ScreenPolicy.resume(byOwner = true)
            registry.setEnabled(LearningModule.ID, true)
            unfinishedRestore.writeText("unfinished")
            observe()
            assertEquals("authorized, so it waits", 1, waiting())
            atKeyUse(1, revoke)
            observe()
            assertEquals("$revoke", 1, waiting())
            assertTrue(unfinishedRestore.delete())
        }
        assertEquals(0, counted())
    }

    /** Another thread presses Stop while a write is under way: once Stop has returned, the file never changes. */
    private fun nothingChangesAfterItReturned(keyUse: Int, revoke: () -> Unit) {
        observe()
        val writing = CountDownLatch(1)
        val finish = CountDownLatch(1)
        atKeyUse(keyUse) { writing.countDown(); finish.await(HANG, TimeUnit.SECONDS) }
        val worker = thread { observe() }
        assertTrue(writing.await(HANG, TimeUnit.SECONDS))
        var atReturn: ByteArray? = null
        val owner = thread { revoke(); atReturn = countsFile.readBytes() }
        owner.join(PAUSE_MS)
        finish.countDown()
        owner.join(); worker.join()
        assertArrayEquals("a write landed after he was told it stopped", atReturn, countsFile.readBytes())
        assertEquals(0, waiting())
    }

    @Test fun afterStopReturnedNoWriteLands() = (1..KEY_USES).forEach {
        nothingChangesAfterItReturned(it, ::stop)
        ScreenPolicy.resume(byOwner = true)
    }

    @Test fun afterTheSwitchReturnedNoWriteLands() = (1..KEY_USES).forEach {
        nothingChangesAfterItReturned(it, ::switchOff)
        registry.setEnabled(LearningModule.ID, true)
    }

    /** One write is under way, a second observation has passed its check and waits in line, then he presses Stop. */
    @Test fun anObservationWaitingInLineIsNotCountedAfterStop() {
        observe()
        val writing = CountDownLatch(1)
        val finish = CountDownLatch(1)
        atKeyUse(KEY_USES) { writing.countDown(); finish.await(HANG, TimeUnit.SECONDS) }
        val first = thread { observe() }
        assertTrue(writing.await(HANG, TimeUnit.SECONDS))
        val second = thread { observe() }
        while (second.state != Thread.State.BLOCKED) Thread.yield()
        val owner = thread { stop() }
        while (!ScreenPolicy.stopped.get()) Thread.yield()
        finish.countDown()
        listOf(first, second, owner).forEach { it.join() }
        assertEquals("neither the one that had not taken effect nor the one in line is counted", 1, counted())
        assertEquals(0, waiting())
    }

    /**
     * The same moment, when the first one was already allowed to take effect: it is kept and shown as not finished
     * until it has, and the one in line is still not counted.
     */
    @Test fun theOneInItsLastStepIsKeptAndTheOneInLineIsNotCountedAfterStop() {
        observe()
        val real = checkNotNull(LearningPermit.of(registry))
        val allowed = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val permit = LearningPermit {
            real.holds().also { yes ->
                if (yes && Throwable().stackTrace.any { it.className == LastStep::class.java.name }) {
                    allowed.countDown()
                    finish.await(HANG, TimeUnit.SECONDS)
                }
            }
        }
        val first = thread {
            runBlocking(PhoneIntents.Owner("call Sami")) { ExperienceObserver.observed(phone, refusal, now, permit) }
        }
        assertTrue(allowed.await(HANG, TimeUnit.SECONDS))
        val second = thread { observe() }
        while (second.state != Thread.State.BLOCKED) Thread.yield()
        stop()
        assertTrue("returned, and says that one is not finished", LearningPermit.unresolved.value && first.isAlive)
        finish.countDown()
        listOf(first, second).forEach { it.join() }
        assertEquals("the one being written is kept, the one in line is not counted", 2, counted())
        assertEquals(0, waiting())
        assertTrue(!LearningPermit.unresolved.value)
    }

    /** What was authorized and safely stored before a Stop is neither lost nor counted twice. */
    @Test fun whatWasStoredWithAuthorizationSurvivesStopAndIsCountedOnce() {
        unfinishedRestore.writeText("unfinished")
        repeat(2) { observe() }
        stop()
        assertTrue(unfinishedRestore.delete())
        observe()
        assertEquals("nothing is counted while stopped", 0, counted())
        assertEquals("nothing already authorized is lost", 2, waiting())
        ScreenPolicy.resume(byOwner = true)
        assertEquals("resuming alone counts nothing", 0, counted())
        observe()
        assertEquals(3, counted())
        assertEquals(0, waiting())
        observe()
        assertEquals("never again", 4, counted())
    }

    private companion object {
        const val HANG = 20L
        const val PAUSE_MS = 400L
        /** Reading the counts, checking the old file before replacing it, sealing the new one. */
        const val KEY_USES = 3
    }
}
