package org.ecangi.agent.iaaa.selfimprove

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FailureLogTest {
    private fun tempFile() = File(createTempDir(), "log.json")

    @Test fun recordsPersistAcrossInstancesAndAreTrimmed() {
        val file = tempFile()
        FailureLog(file).record(FailureLog.Kind.TOOL_FAILURE, "read_web_page:www.iea.org", "  solar   in  Lebanon ")
        val events = FailureLog(file).all()
        assertEquals(1, events.size)
        assertEquals("read_web_page:www.iea.org", events[0].key)
        assertEquals("solar in Lebanon", events[0].example)
    }

    @Test fun keepsOnlyTheNewestEvents() {
        val log = FailureLog(tempFile())
        repeat(FailureLog.MAX_EVENTS + 5) { log.record(FailureLog.Kind.PROVIDER_ERROR, "HTTP 503", "q$it",
            now = it.toLong()) }
        val events = log.all()
        assertEquals(FailureLog.MAX_EVENTS, events.size)
        assertEquals("q5", events.first().example)
    }

    @Test fun damagedFileIsSetAsideAndANewLogStarts() {
        val file = tempFile()
        file.writeText("not json")
        assertTrue(FailureLog(file).all().isEmpty())
        assertTrue(file.parentFile!!.listFiles()!!.any { it.name.startsWith("log.json.damaged-") })
    }
}
