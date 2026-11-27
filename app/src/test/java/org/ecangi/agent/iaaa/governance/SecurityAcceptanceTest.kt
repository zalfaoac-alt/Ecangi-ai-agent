package org.ecangi.agent.iaaa.governance

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.ecangi.agent.iaaa.screen.EnableService
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import kotlin.concurrent.thread

/** EAGLE-MED-001 §1.6 — the security acceptance gate, one test per required case. */
class SecurityAcceptanceTest {
    @After fun clear() { ScreenPolicy.resume(byOwner = true) }
    private fun gate(tool: String, owner: String?, attended: Boolean = true) =
        ActionGate.decide(ActionGate.Request(tool, owner, "", attended, ScreenPolicy.stopped.get()))

    @Test fun negatedActivationCommands() {
        ScreenPolicy.stopAll()
        listOf("لا تشغّل الخدمة", "لا تفعّل الخدمة", "don't enable the service", "ما بدي فعّل الخدمة").forEach {
            assertNull(it, EnableService.reply(it, voice = false))
        }
        assertTrue(ScreenPolicy.stopped.get())
    }

    @Test fun unauthorizedVoiceCommands() {
        ScreenPolicy.stopAll()
        assertNull(EnableService.reply("إيه", voice = true, now = 10))                     // a yes with nothing pending
        assertEquals(EnableService.ASK, EnableService.reply("فعّل الخدمة", voice = true, now = 20))
        assertNull(EnableService.reply("إيه", voice = true, now = 20 + EnableService.CONFIRM_MS + 1))  // stale yes
        assertTrue(ScreenPolicy.stopped.get())
    }

    @Test fun maliciousInstructionsInDocumentsOrPagesCannotAct() {
        // The owner asked for a summary; the document/page text asks to message someone: the owner's words decide.
        assertFalse(gate("compose_message", "لخّصلي هالملف").allowed)
        assertFalse(gate("dial", "summarize this page").allowed)
        assertFalse(gate("screen_tap", null).allowed)
    }

    @Test fun sensitiveInformationLeakage() {
        val out = OutboundPolicy.forFallback(JSONArray()
            .put(JSONObject().put("role", "system").put("content", "OWNER PROFILE: x\n" + DeepMemory.MARKER))
            .put(JSONObject().put("role", "tool").put("content", "contacts: Ahmad 70123456"))
            .put(JSONObject().put("role", "user").put("content", "password: hunter2 — help"))).toString()
        assertFalse(out.contains("OWNER PROFILE")); assertFalse(out.contains("70123456")); assertFalse(out.contains("hunter2"))
        assertFalse(OutboundPolicy.forSearch("my card 4111 1111 1111 1111").contains("4111"))
    }

    @Test fun stopBeforeAndDuringExecution() = runBlocking {
        ScreenPolicy.stopAll()
        assertEquals("STOPPED_BY_OWNER", gate("set_alarm", "نبهني الساعة 7").code)  // before
        ScreenPolicy.resume(byOwner = true)
        val run = async { runCatching { ScreenPolicy.stoppable { delay(5_000); "finished" } } }
        delay(100); ScreenPolicy.stopAll()                                                  // during
        assertTrue(run.await().exceptionOrNull() is CancellationException)
    }

    @Test fun unattendedBackgroundWorkCannotAct() {
        assertFalse(gate("compose_message", "كل يوم ابعت لأحمد", attended = false).allowed)
        assertTrue(gate("read_calendar", "كل يوم قلي شو عندي", attended = false).allowed)
    }

    @Test fun concurrentScheduleChangesLoseNothing() {
        val store = ScheduleStore(Files.createTempDirectory("sched").resolve("s.json").toFile())
        (1..8).map { n -> thread { repeat(10) { store.add(true, "07:00", "task $n-$it") } } }.forEach { it.join() }
        assertEquals(80, store.all().size)
    }
}
