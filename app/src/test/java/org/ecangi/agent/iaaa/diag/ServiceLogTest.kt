package org.ecangi.agent.iaaa.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class ServiceLogTest {
    @get:Rule val folder = TemporaryFolder()
    private val deep = Service(Service.Kind.DEEPSEEK)
    private fun file() = File(folder.root, "services.json")
    private fun log() = ServiceLog(file())

    @Test fun `failures in a row are counted from the first and a success ends them`() {
        assertTrue(log().note(deep, null, 1_000))
        log().note(deep, Fault.SERVER, 2_000)
        log().note(deep, Fault.TIMEOUT, 5_000)
        assertEquals(ServiceState(deep, 1_000, 2, 2_000, 5_000, Fault.TIMEOUT), log().all().single())
        log().note(deep, null, 5_001)
        assertEquals(ServiceState(deep, 5_001, 0, 0, 5_000, null), log().all().single())
    }

    @Test fun `a busy hour does not write at every success`() {
        log().note(deep, null, 1_000)
        val written = file().readBytes()
        assertTrue(log().note(deep, null, 1_000 + ServiceLog.QUIET_MS - 1))
        assertTrue(written.contentEquals(file().readBytes()))
        log().note(deep, null, 1_000 + ServiceLog.QUIET_MS)
        assertEquals(1_000 + ServiceLog.QUIET_MS, log().all().single().worked)
        log().note(deep, null, 500)
        assertEquals("a clock set back is written, not ignored", 500, log().all().single().worked)
    }

    @Test fun `two services of one kind are kept apart`() {
        val one = Service(Service.Kind.MCP, "a.example"); val two = Service(Service.Kind.MCP, "b.example")
        log().note(one, Fault.SERVER, 1); log().note(two, null, 2)
        assertEquals(mapOf(one to 1, two to 0), log().all().associate { it.service to it.failures })
    }

    @Test fun `requests that end together are all counted`() {
        val pool = Executors.newFixedThreadPool(8)
        try { pool.invokeAll((1..80).map { n -> Callable { log().note(deep, Fault.SERVER, n.toLong()) } }).forEach {
            assertTrue(it.get()) } }
        finally { pool.shutdownNow() }
        assertEquals(80, log().all().single().failures)
    }

    @Test fun `a record that cannot be opened is not taken for a clean one, nor written over`() {
        file().writeText("{broken")
        assertThrows(Exception::class.java) { log().all() }
        assertFalse(log().note(deep, null, 1))
        assertEquals("{broken", file().readText())
    }

    @Test fun `a full phone is reported to the caller`() {
        assertFalse(ServiceLog(File(folder.newFile("not-a-folder"), "services.json")).note(deep, null, 1))
    }
}
