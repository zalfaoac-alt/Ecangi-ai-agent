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
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.ReturnedToolResult
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.tools.ForgetNativeTool
import org.ecangi.agent.iaaa.tools.RecallNativeTool
import org.ecangi.agent.iaaa.tools.RememberNativeTool
import org.json.JSONObject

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
    @Test fun interruptedRestoreHidesPartlyRestoredNotesAndBlocksMutations() = runBlocking {
        val gate = MemoryRestoreAccess()
        val journal = MemoryRestoreJournal(File(folder.root, "checkpoint"))
        val bytes = byteArrayOf(4, 2)
        val file = File(folder.root, "notes.json")
        val memory = SovereignMemory(MemoryStore(file))
        val note = memory.remember("before", "synthetic original")
        val tools = listOf(RecallNativeTool(memory), RememberNativeTool(memory), ForgetNativeTool(memory))
            .map { gate.guardTool(it, journal::pending) }
        assertTrue(runCatching {
            gate.exclusive { journal.applySuspending(bytes, listOf(
                { memory.remember("restoring", "synthetic partial") }, { error("stage interrupted") }, {}, {}
            )) }
        }.isFailure)
        val committed = file.readBytes()
        val args = listOf(JSONObject(), JSONObject().put("key", "new").put("value", "outside restore"),
            JSONObject().put("id", note.id))
        for ((tool, arg) in tools.zip(args)) {
            val out = tool.execute(arg)
            val call = NativeToolCall("fixture", tool.definition.name, arg.toString())
            assertFalse(tool.definition.name, ReturnedToolResult.record(call, out).success)
            assertEquals("MEMORY_RESTORE_PENDING", JSONObject(out).getJSONObject("error").getString("code"))
            assertFalse(out.contains("synthetic partial"))
            assertArrayEquals(committed, file.readBytes())
        }
        gate.exclusive {
            journal.applySuspending(bytes, listOf({ fail("completed stage ran twice") }, {}, {}, {}))
        }
        val recall = JSONObject(tools.first().execute(JSONObject()))
        assertEquals(2, recall.getInt("count"))
        assertTrue(recall.toString().contains("synthetic partial"))
    }

    @Test fun activeRestoreHoldsNativeToolsBeforeTheFirstCheckpoint() = runBlocking {
        val gate = MemoryRestoreAccess()
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val memory = SovereignMemory(MemoryStore(File(folder.root, "active.json")))
        val tool = gate.guardTool(RecallNativeTool(memory)) { false }
        val restore = async { gate.exclusive { entered.complete(Unit); resume.await() } }
        try {
            withTimeout(5000) { entered.await() }
            val out = withTimeout(5000) { JSONObject(tool.execute(JSONObject())) }
            assertEquals("MEMORY_RESTORE_PENDING", out.getJSONObject("error").getString("code"))
        } finally {
            resume.complete(Unit)
        }
        withTimeout(5000) { restore.await() }
        assertEquals("ok", JSONObject(tool.execute(JSONObject())).getString("status"))
    }

}
