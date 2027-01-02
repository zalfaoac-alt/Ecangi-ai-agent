package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MemoryRestoreAccessTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun failedStageIsHeldUntilSameRestoreFinishes() = runBlocking {
        val gate = MemoryRestoreAccess()
        val journal = MemoryRestoreJournal(File(folder.root, "restore"))
        val bytes = byteArrayOf(4, 1)
        var visible = "old"
        val stages = listOf<() -> Unit>({ visible = "partial" }, { error("injected write failure") }, {}, {})
        assertTrue(runCatching { gate.exclusive { journal.applySuspending(bytes,
            stages.map { suspend { it() } }) } }.isFailure)
        assertTrue(journal.pending())
        assertEquals("partial", visible)
        assertEquals("held", gate.localOr(journal::pending, "held") { fail("partial data used"); visible })
        gate.exclusive {
            journal.applySuspending(bytes, listOf(
                { fail("completed stage replayed") }, { visible = "complete" }, {}, {}
            ))
        }
        assertFalse(journal.pending())
        assertEquals("complete", gate.localOr(journal::pending, "held") { visible })
    }

    @Test fun activeRestoreDoesNotWaitOrEvaluateLocalCallbacks() = runBlocking {
        val gate = MemoryRestoreAccess()
        val inside = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val restore = async {
            gate.exclusive {
                inside.complete(Unit)
                finish.await()
            }
        }
        try {
            withTimeout(5000) { inside.await() }
            assertEquals("held", gate.localOr({ fail("busy restoration touched journal"); false }, "held") {
                fail("busy restoration read memory"); "visible"
            })
        } finally {
            finish.complete(Unit)
        }
        withTimeout(5000) { restore.await() }
        assertEquals("visible", gate.localOr({ false }, "held") { "visible" })
    }

    @Test fun projectionFailureReleasesTheRestoreGuard() = runBlocking {
        val gate = MemoryRestoreAccess()
        assertThrows(IllegalStateException::class.java) {
            gate.localOr({ false }, "held") { error("synthetic local I/O failure") }
        }
        assertEquals("restored", withTimeout(5000) { gate.exclusive { "restored" } })
    }

    /** AL-MEM-05, the defect itself: a second ordinary operation used to be answered as if a restore were running. */
    @Test fun ordinaryOperationsNeverRefuseEachOther() = runBlocking {
        val gate = MemoryRestoreAccess()
        val inner = gate.localOr({ false }, "refused") { gate.localOr({ false }, "refused") { "both ran" } }
        assertEquals("both ran", inner)
        val threads = 8
        val together = java.util.concurrent.CyclicBarrier(threads)   // passes only if all are inside at the same time
        val results = java.util.Collections.synchronizedList(mutableListOf<String>())
        List(threads) {
            kotlin.concurrent.thread {
                results += gate.localOr({ false }, "refused") {
                    together.await(10, java.util.concurrent.TimeUnit.SECONDS); "ran"
                }
            }
        }.forEach { it.join() }
        assertEquals(List(threads) { "ran" }, results.toList())
    }

    /** Threads that meet at the gate all the time: none is refused, and the count comes back to zero. */
    @Test fun heavyTrafficLeavesTheGateBalanced() = runBlocking {
        val gate = MemoryRestoreAccess()
        val refused = java.util.concurrent.atomic.AtomicInteger()
        List(8) {
            kotlin.concurrent.thread {
                repeat(50_000) { if (!gate.localOr({ false }, false) { true }) refused.incrementAndGet() }
            }
        }.forEach { it.join() }
        assertEquals(0, refused.get())
        assertEquals("alone", withTimeout(5_000) { gate.exclusive { "alone" } })
    }

    @Test fun concurrentChangesAreSerializedAndNoneIsLost() = runBlocking {
        val gate = MemoryRestoreAccess()
        var plain = 0   // no lock of its own: only the gate protects it
        withTimeout(20_000) {
            List(50) {
                launch(Dispatchers.Default) {
                    repeat(40) { gate.change({ false }, Unit) { val v = plain; yield(); plain = v + 1 } }
                }
            }.forEach { it.join() }
        }
        assertEquals(2_000, plain)
    }

    @Test fun aRestoreRunsAloneAndAChangeWaitsForItInsteadOfBeingDropped() = runBlocking {
        val gate = MemoryRestoreAccess()
        val inside = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val order = java.util.Collections.synchronizedList(mutableListOf<String>())
        val restore = async(Dispatchers.Default) {
            gate.exclusive { inside.complete(Unit); finish.await(); order += "restored" }
        }
        withTimeout(5_000) { inside.await() }
        val change = async(Dispatchers.Default) { gate.change({ false }, "dropped") { order += "changed"; "saved" } }
        kotlinx.coroutines.delay(50)
        assertTrue(order.isEmpty())
        finish.complete(Unit)
        withTimeout(5_000) { restore.await(); assertEquals("saved", change.await()) }
        assertEquals(listOf("restored", "changed"), order.toList())
    }

    @Test fun aRestoreWaitsForWorkInsideAndIsNotStarvedByNewWork() = runBlocking {
        val gate = MemoryRestoreAccess()
        val working = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val stop = java.util.concurrent.atomic.AtomicBoolean()
        val local = async(Dispatchers.Default) {
            gate.change({ false }, Unit) { working.complete(Unit); release.await() }
        }
        withTimeout(5_000) { working.await() }
        val restore = async(Dispatchers.Default) { gate.exclusive { "restored" } }
        val busy = List(3) {
            launch(Dispatchers.Default) { while (!stop.get()) { gate.localOr({ false }, Unit) {}; yield() } }
        }
        kotlinx.coroutines.delay(50)
        assertFalse(restore.isCompleted)
        release.complete(Unit)
        withTimeout(5_000) { local.await(); assertEquals("restored", restore.await()) }
        stop.set(true)
        busy.forEach { it.join() }
    }

    /** Stop cancels the coroutine: whatever it held or waited for is free again. */
    @Test fun cancellationAtEveryPointLeavesTheGateFree() = runBlocking {
        val gate = MemoryRestoreAccess()
        val never = CompletableDeferred<Unit>()
        val inChange = launch(Dispatchers.Default) { gate.change({ false }, Unit) { never.await() } }
        val waitingChange = launch(Dispatchers.Default) {
            kotlinx.coroutines.delay(20)
            gate.change({ false }, Unit) { never.await() }
        }
        val waitingRestore = launch(Dispatchers.Default) {
            kotlinx.coroutines.delay(20)
            gate.exclusive { never.await() }
        }
        kotlinx.coroutines.delay(80)
        listOf(waitingRestore, waitingChange, inChange).forEach { it.cancel(); it.join() }
        assertEquals("free", withTimeout(5_000) { gate.change({ false }, "held") { "free" } })
        assertEquals("free", withTimeout(5_000) { gate.exclusive { "free" } })
        val inRestore = launch(Dispatchers.Default) { gate.exclusive { never.await() } }
        kotlinx.coroutines.delay(50)
        inRestore.cancel(); inRestore.join()
        assertEquals("free", gate.localOr({ false }, "held") { "free" })
        assertEquals("needs him", gate.change({ true }, "needs him") { "written over an unfinished restore" })
    }
}
