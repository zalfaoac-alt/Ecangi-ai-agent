package org.ecangi.agent.iaaa.orchestra

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.composio.ComposioError
import org.ecangi.agent.iaaa.composio.ComposioFailure
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.app
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.hit
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.lead
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.access
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.option
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.request
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolScoutTest {
    private val ports = OrchestraFixtures.Ports()
    private val picker = ToolPicker(OrchestraFixtures.experience())
    private fun scout(ms: Long = 5_000) = ToolScout(ports, picker, ms, ms)
    private fun look(r: ToolRequest, ms: Long = 5_000) = runBlocking { scout(ms).look(r) }
    private fun best(r: ToolScout.Result) = r.picks.map { it.firstOrNull()?.option?.key }

    @Test fun everyStepGetsItsOwnToolFromWhicheverSourceHasIt() {
        ports.phone = { listOf(option("phone:read_calendar", "read_calendar", "Read calendar events",
            access("phone", ToolCost.FREE))) }
        ports.known = { listOf(option("mcp:s/translate_text", "translate_text", "Translate text")) }
        ports.catalog = { listOf(app("sheets", connected = true)) }
        val append = listOf(hit("SHEETS_APPEND", "sheets", "Append a row"))
        ports.search = { if ("spreadsheet" in it) append else emptyList() }
        val r = look(request(step("read calendar events"), step("translate text"),
            step("append a row to a spreadsheet")))
        assertEquals(listOf("phone:read_calendar", "mcp:s/translate_text", "composio:SHEETS_APPEND"), best(r))
        assertEquals(ToolScout.OK, r.sources[ToolScout.COMPOSIO])
        assertEquals("a covered task needs no unknown servers", ToolScout.NOT_ASKED, r.sources[ToolScout.REGISTRY])
        assertEquals(1, ports.asked.count { it == "catalog" })
    }

    @Test fun oneFailingSourceNeverHidesTheOthers() {
        ports.search = { throw ComposioFailure(ComposioError.RATE_LIMIT) }
        ports.phone = { throw IllegalStateException("broken") }
        ports.known = { listOf(option("mcp:s/translate_text", "translate_text", "Translate text")) }
        val r = look(request(step("translate text")))
        assertEquals(listOf("mcp:s/translate_text"), best(r))
        assertEquals("RATE_LIMIT", r.sources[ToolScout.COMPOSIO]); assertEquals("PROVIDER", r.sources[ToolScout.PHONE])
        assertFalse(r.blind)
    }

    @Test fun nothingFoundBecauseASourceFailedIsNotReportedAsNothingExists() {
        ports.search = { throw ComposioFailure(ComposioError.NETWORK) }
        assertTrue(look(request(step("translate text"))).blind)
        ports.search = { emptyList() }
        assertFalse(look(request(step("translate text"))).blind)
    }

    @Test fun aBrokenConnectionListDoesNotStopTheSearch() {
        ports.catalog = { throw ComposioFailure(ComposioError.PROVIDER) }
        ports.search = { listOf(hit("DEEPL_TRANSLATE", "deepl", "Translate text", connected = true)) }
        assertEquals(listOf("composio:DEEPL_TRANSLATE"), best(look(request(step("translate text")))))
    }

    @Test fun unknownServersAreSearchedOnlyForUncoveredStepsAndOnlyByTopic() {
        ports.known = { listOf(option("mcp:s/translate_text", "translate_text", "Translate text")) }
        ports.registry = { listOf(lead("chess", "https://chess.example.com/mcp")) }
        val r = look(request(step("translate text", "translation"), step("analyse a chess game", "chess"),
            step("identify a bird call")))
        assertEquals(listOf("registry:chess"), ports.asked.filter { it.startsWith("registry") })
        assertEquals(listOf("mcp:s/translate_text", "lead:https://chess.example.com/mcp", null), best(r))
    }

    @Test fun onPhoneOnlySendsNothing() {
        ports.phone = { listOf(option("phone:set_alarm", "set_alarm", "Set an alarm")) }
        val r = look(request(step("set an alarm", "alarm"), step("unknown thing", "thing"), onPhone = true))
        assertTrue(ports.asked.isEmpty())
        assertEquals(listOf("phone:set_alarm", null), best(r)); assertFalse(r.blind)
    }

    @Test fun switchedOffModulesAreNotAskedEvenBetweenTwoSteps() {
        ports.registryOn = false
        ports.search = { ports.composioOn = false; emptyList() }
        val r = look(request(step("first need", "one"), step("second need", "two")))
        assertEquals(1, ports.asked.count { it.startsWith("composio:") })
        assertEquals(ToolScout.OFF, r.sources[ToolScout.COMPOSIO])
        assertEquals(ToolScout.OFF, r.sources[ToolScout.REGISTRY])
        ports.asked.clear(); look(request(step("first need")))
        assertTrue(ports.asked.isEmpty())
    }

    @Test fun aSlowSourceKeepsWhatItAlreadyFound() {
        ports.search = { need ->
            if ("translate" in need) listOf(hit("DEEPL_TRANSLATE", "deepl", "Translate text", connected = true))
            else { Thread.sleep(60_000); emptyList() }
        }
        ports.catalog = { listOf(app("deepl", connected = true)) }
        val r = look(request(step("translate text"), step("something slow")), ms = 400)
        assertEquals("composio:DEEPL_TRANSLATE", best(r).first())
        assertEquals(ToolScout.SLOW, r.sources[ToolScout.COMPOSIO])
    }

    @Test fun stopEndsTheSearchEvenWhenTheConnectionReportsANetworkError() = runBlocking {
        val began = CompletableDeferred<Unit>()
        ports.search = {
            began.complete(Unit)
            // What the real client reports when its thread is interrupted.
            runCatching { Thread.sleep(60_000) }.onFailure { throw ComposioFailure(ComposioError.NETWORK) }
            emptyList()
        }
        ports.registry = { listOf(lead("late", "https://late.example.com/mcp")) }
        val search = async(Dispatchers.Default) { scout(30_000).look(request(step("some need", "late"))) }
        began.await(); search.cancelAndJoin()
        assertTrue(search.isCancelled)
        assertTrue("nothing is asked after Stop", ports.asked.none { it.startsWith("registry") })
    }

    @Test fun namesFoundAreHandedToTheExecutor() = runBlocking {
        ports.search = { listOf(hit("DEEPL_TRANSLATE", "deepl", "x")) }
        ports.catalog = { listOf(app("deepl")) }
        val names = mutableListOf<String>()
        scout().look(request(step("translate text"))) { names += it }
        assertEquals(listOf("DEEPL_TRANSLATE"), names)
    }
}
