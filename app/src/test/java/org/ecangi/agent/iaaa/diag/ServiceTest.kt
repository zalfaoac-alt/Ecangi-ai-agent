package org.ecangi.agent.iaaa.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServiceTest {
    @Test fun `a report names the kind and a mark, never what he called it`() {
        val mine = Service(Service.Kind.MCP, "clinic.private.example")
        assertFalse("clinic" in mine.label)
        assertFalse("clinic" in mine.id)
        assertEquals("clinic.private.example", mine.shown)
        assertNotEquals(mine.label, Service(Service.Kind.MCP, "other.example").label)
        assertEquals("DeepSeek", Service(Service.Kind.DEEPSEEK).label)
    }

    @Test fun `each answer of a service is read for what it says about the service`() {
        assertEquals(listOf(Fault.KEY_REFUSED, Fault.KEY_REFUSED, Fault.NO_BALANCE, Fault.LIMIT, Fault.SERVER,
            Fault.SERVER),
            listOf(401, 403, 402, 429, 500, 503).map(Fault::of))
        listOf(200, 202, 400, 404, 422).forEach { assertNull("$it is not a fault of the service", Fault.of(it)) }
    }
}
