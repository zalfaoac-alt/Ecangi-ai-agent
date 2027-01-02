package org.ecangi.agent.iaaa

import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.File

class MemoryProviderTest {

    @After fun teardown() { MemoryProvider.resetForTests() }

    @Test fun peekBeforeInitReturnsNull() {
        MemoryProvider.resetForTests()
        assertNull(MemoryProvider.peek())
    }

    @Test fun getOrInitInitializes() {
        val tmp = File.createTempFile("mpt", ".json").also { it.delete() }
        try {
            val mem = MemoryProvider.getOrInit { tmp }
            assertNotNull(mem)
            assertSame(mem, MemoryProvider.peek())
        } finally { tmp.delete() }
    }

    @Test fun getOrInitIsIdempotent() {
        val tmp = File.createTempFile("mpt", ".json").also { it.delete() }
        try {
            val a = MemoryProvider.getOrInit { tmp }
            val b = MemoryProvider.getOrInit { File("/nonexistent/should/not/be/used") }
            assertSame(a, b)
        } finally { tmp.delete() }
    }
}
