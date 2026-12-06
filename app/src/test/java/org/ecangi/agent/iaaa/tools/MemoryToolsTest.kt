package org.ecangi.agent.iaaa.tools

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File

class MemoryToolsTest {
    private lateinit var tempFile: File
    private lateinit var memory: SovereignMemory
    private lateinit var remember: RememberNativeTool
    private lateinit var recall: RecallNativeTool
    private lateinit var forget: ForgetNativeTool
    private lateinit var gate: SessionToolApproval

    @Before fun setup() {
        tempFile = File.createTempFile("tools_test", ".json")
        tempFile.delete()
        memory = SovereignMemory(MemoryStore(tempFile))
        remember = RememberNativeTool(memory)
        recall = RecallNativeTool(memory)
        gate = SessionToolApproval()
        forget = ForgetNativeTool(memory, gate)
    }
    @After fun teardown() { tempFile.delete() }

    @Test fun toolsHaveCorrectDefinitions() {
        assertEquals("remember", remember.definition.name)
        assertEquals("recall", recall.definition.name)
        assertEquals("forget", forget.definition.name)
        assertTrue(remember.definition.parameters.has("properties"))
    }

    @Test fun rememberStoresAndReturnsId() = runBlocking {
        val out = remember.execute(JSONObject().put("key","name").put("value","إينياس"))
        val obj = JSONObject(out)
        assertEquals("saved", obj.getString("status"))
        assertEquals("name", obj.getString("key"))
        assertTrue(obj.getString("id").isNotBlank())
    }

    @Test fun rememberMissingKeyReturnsError() = runBlocking {
        val out = remember.execute(JSONObject().put("value","x"))
        assertEquals("error", JSONObject(out).getString("status"))
    }

    @Test fun recallByKeyReturnsEntries() = runBlocking {
        remember.execute(JSONObject().put("key","c").put("value","blue"))
        remember.execute(JSONObject().put("key","c").put("value","red"))
        val out = JSONObject(recall.execute(JSONObject().put("key","c")))
        assertEquals("ok", out.getString("status"))
        assertEquals(2, out.getInt("count"))
    }

    @Test fun recallAllReturnsAll() = runBlocking {
        remember.execute(JSONObject().put("key","a").put("value","1"))
        remember.execute(JSONObject().put("key","b").put("value","2"))
        val out = JSONObject(recall.execute(JSONObject()))
        assertEquals(2, out.getInt("count"))
    }

    @Test fun forgetByIdRemoves() = runBlocking {
        val saved = JSONObject(remember.execute(JSONObject().put("key","x").put("value","y")))
        val id = saved.getString("id")
        val out = review(JSONObject().put("id", id))
        assertEquals(1, out.getInt("removed"))
        assertEquals(0, JSONObject(recall.execute(JSONObject().put("key","x"))).getInt("count"))
    }

    @Test fun forgetByKeyRemovesAll() = runBlocking {
        remember.execute(JSONObject().put("key","k").put("value","1"))
        remember.execute(JSONObject().put("key","k").put("value","2"))
        val out = review(JSONObject().put("key","k"))
        assertEquals(2, out.getInt("removed"))
    }

    @Test fun sameKeyAddedDuringReviewRejectsAllAndDoesNotTouchTrash() = runBlocking {
        val before = memory.remember("shared", "before approval")
        val out = review(JSONObject().put("key", "shared")) { card ->
            assertTrue(card.preview.contains(before.id))
            assertTrue(card.preview.contains(before.timestamp.toString()))
            assertTrue(card.preview.contains(before.value))
            memory.remember("shared", "not shown")
        }
        assertEquals("MEMORY_REVIEW_CHANGED", out.getString("reason"))
        assertEquals(listOf("before approval", "not shown"), memory.recall("shared").map { it.value })
        assertTrue(memory.trashed().isEmpty())
    }

    @Test fun disappearanceDuringReviewDoesNotPartiallyDeleteRemainingMatches() = runBlocking {
        val first = memory.remember("shared", "first")
        val second = memory.remember("shared", "second")
        val out = review(JSONObject().put("key", "shared")) { memory.forget(second.id) }
        assertEquals("MEMORY_REVIEW_CHANGED", out.getString("reason"))
        assertEquals(listOf(first), memory.recall("shared"))
        assertEquals(listOf(second), memory.trashed())
    }

    @Test fun unrelatedNewRecordIsNotTrashedAndDoesNotInvalidateMatchingRows() = runBlocking {
        val first = memory.remember("reviewed", "first")
        val second = memory.remember("reviewed", "second")
        val out = review(JSONObject().put("key", "reviewed")) { memory.remember("other", "keep") }
        assertEquals(2, out.getInt("removed"))
        assertEquals(setOf(first.id, second.id), memory.trashed().map { it.id }.toSet())
        assertEquals("keep", memory.recallAll().single().value)
    }

    @Test fun rawToolCannotDeleteWithoutItsOwnReviewedGrant() = runBlocking {
        val note = memory.remember("fixture", "keep")
        val out = JSONObject(ForgetNativeTool(memory).execute(JSONObject().put("id", note.id)))
        assertEquals("APPROVAL_REQUIRED_OR_DENIED", out.getString("reason"))
        assertEquals(listOf(note), memory.recallAll())
        assertTrue(memory.trashed().isEmpty())
    }

    @Test fun changedArgumentsAndOldDecisionNeverAuthorizeAnotherDeletion() = runBlocking {
        val first = memory.remember("fixture", "first")
        val second = memory.remember("fixture", "second")
        val args = JSONObject().put("id", first.id)
        var old = ""
        val out = review(args) {
            old = it.id
            args.put("id", second.id)
        }
        assertEquals("MEMORY_REVIEW_CHANGED", out.getString("reason"))
        val later = async(start = CoroutineStart.UNDISPATCHED) { forget.execute(args) }
        val card = requireNotNull(gate.pending.value)
        gate.decide(old, true)
        assertFalse(later.isCompleted)
        gate.decide(card.id, false)
        assertEquals("APPROVAL_REQUIRED_OR_DENIED", JSONObject(later.await()).getString("reason"))
        assertEquals(listOf(first, second), memory.recallAll())
        assertTrue(memory.trashed().isEmpty())
    }

    private suspend fun review(
        args: JSONObject, change: suspend (org.ecangi.agent.cleanv2.PendingToolApproval) -> Unit = {}
    ): JSONObject = coroutineScope {
        val request = async(start = CoroutineStart.UNDISPATCHED) { forget.execute(args) }
        val shown = requireNotNull(gate.pending.value)
        change(shown)
        gate.decide(shown.id, true)
        JSONObject(request.await())
    }

    @Test fun forgetMissingParamsReturnsError() = runBlocking {
        val out = JSONObject(forget.execute(JSONObject()))
        assertEquals("error", out.getString("status"))
    }
}
