package org.ecangi.agent.iaaa.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceListTest {
    private val deep = Service(Service.Kind.DEEPSEEK)
    private val mail = Service(Service.Kind.GMAIL)

    @Test fun `every service he set up is listed, also one never used`() {
        val known = listOf(ServiceState(mail, 5), ServiceState(Service(Service.Kind.MCP, "removed.example"), 5))
        assertEquals(listOf(ServiceState(deep), ServiceState(mail, 5)),
            ServiceList.join(listOf(deep, mail, deep), known))
    }

    @Test fun `a line claims no more than what was seen`() {
        assertEquals("DeepSeek: set up, not used since this record began", ServiceList.line(ServiceState(deep)))
        assertTrue(ServiceList.line(ServiceState(deep, 1_000)).startsWith(
            "DeepSeek: WORKING when last used (last worked "))
        val once = ServiceList.line(ServiceState(deep, 0, 1, 5, 5, Fault.SERVER))
        assertTrue(once, "last request failed" in once)
        assertFalse(once, "last worked" in once)
        assertTrue("NOT WORKING, 2 failures" in ServiceList.line(ServiceState(deep, 0, 2, 5, 5, Fault.KEY_REFUSED)))
    }
}
