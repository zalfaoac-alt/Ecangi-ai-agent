package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.MemoryWriteHealth.Kind.FACTS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryWriteHealthTest {
    @Test fun aFailureStaysVisibleUntilASaveSucceedsAndStopPassesThrough() = runBlocking {
        MemoryWriteHealth.saved(FACTS)
        assertNull(MemoryWriteHealth.track(FACTS) { error("disk full") })
        assertTrue(FACTS in MemoryWriteHealth.problems())
        val cancelled = runCatching { MemoryWriteHealth.track(FACTS) { throw CancellationException("stop") } }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
        assertEquals("ok", MemoryWriteHealth.track(FACTS) { "ok" })
        assertTrue(FACTS !in MemoryWriteHealth.problems())
    }
}
