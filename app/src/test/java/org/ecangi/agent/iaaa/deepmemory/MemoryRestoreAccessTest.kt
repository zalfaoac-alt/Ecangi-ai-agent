package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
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
        assertTrue(runCatching { gate.exclusive { journal.applySuspending(bytes, stages.map { suspend { it() } }) } }.isFailure)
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
}
