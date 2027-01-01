package org.ecangi.agent.iaaa.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ServiceRulesTest {
    @get:Rule val folder = TemporaryFolder()
    private val deep = Service(Service.Kind.DEEPSEEK)
    private val minute = 60_000L
    private fun state(service: Service, failures: Int, minutes: Long, fault: Fault) =
        ServiceState(service, 1, failures, minute, minute + minutes * minute, fault)

    @Test fun `a passing moment is not a problem, a lasting one is`() {
        assertFalse(ServiceRules.failing(state(deep, 9, 9, Fault.SERVER)))
        assertFalse(ServiceRules.failing(state(deep, 2, 60, Fault.TIMEOUT)))
        assertTrue(ServiceRules.failing(state(deep, 3, 10, Fault.UNREACHABLE)))
        assertFalse(ServiceRules.failing(state(deep, 1, 0, Fault.KEY_REFUSED)))
        assertTrue("a refused key does not heal by waiting", ServiceRules.failing(state(deep, 2, 0, Fault.KEY_REFUSED)))
        assertFalse(ServiceRules.failing(ServiceState(deep, 5)))
    }

    @Test fun `severity follows how much depends on it, and the cause what is known`() {
        val found = ServiceRules.incidents(listOf(state(deep, 2, 0, Fault.NO_BALANCE),
            state(deep.copy(kind = Service.Kind.GMAIL), 3, 20, Fault.TIMEOUT),
            state(Service(Service.Kind.MCP, "clinic.example"), 3, 20, Fault.SERVER),
            state(Service(Service.Kind.COMPOSIO), 5, 20, Fault.LIMIT)))
        assertEquals(listOf("P2 CONFIRMED provider", "P2 PROBABLE connector", "P3 PROBABLE connector",
            "P3 PROBABLE connector"),
            found.map { "${it.severity} ${it.cause} ${it.component}" })
        assertTrue(found.none { "clinic" in it.toString() })
        assertEquals(4, found.map { it.fingerprint }.toSet().size)
    }

    /** From the failure to the proof that it is over, and its return, on the real stores. */
    @Test fun `it ends when the service answers again, not by silence, and a return is a regression`() {
        var clock = 100 * minute
        val log = ServiceLog(File(folder.root, "s.json"))
        val incidents = IncidentStore(File(folder.root, "i.json")) { clock }
        fun check() {
            val now = Findings.services(log.all())
            now.incidents.forEach { incidents.record(it, "v@aaaaaaa#1") }
            incidents.recheck(now.ran, now.incidents.map { it.fingerprint }.toSet(), "v@aaaaaaa#1", proven = now.proven)
        }
        fun fail() = repeat(2) { log.note(deep, Fault.KEY_REFUSED, clock++) }
        fail(); check(); check()
        assertTrue(incidents.all().single().open)
        clock += 1; log.note(deep, null, clock); check()
        assertEquals(Incident.Status.VERIFIED_RESOLVED, incidents.all().single().status)
        clock += 1; fail(); check()
        val back = incidents.all().single()
        assertEquals(Incident.Status.REOPENED, back.status)
        assertEquals(1, back.returns)
        assertEquals(listOf("DETECTED", "VERIFIED_RESOLVED", "REOPENED"), back.history.map { it.status.name })
    }
    @Test fun distinctNamedServicesWithSameLegacyShortMarkCannotResolveEachOther() {
        val first = Service(Service.Kind.MCP, "fixture-2705.invalid")
        val second = Service(Service.Kind.MCP, "fixture-5871.invalid")
        val firstFault = state(first, 3, 20, Fault.SERVER)
        val secondFault = state(second, 3, 20, Fault.SERVER)
        val incidents = ServiceRules.incidents(listOf(firstFault, secondFault))
        assertEquals(2, incidents.map { it.fingerprint }.toSet().size)
        val proven = ServiceRules.proven(listOf(firstFault, ServiceState(second, worked = 100)))
        assertFalse(incidents[0].fingerprint in proven)
        assertTrue(incidents[1].fingerprint in proven)
        assertFalse(incidents.toString().contains(".invalid"))
    }

}
