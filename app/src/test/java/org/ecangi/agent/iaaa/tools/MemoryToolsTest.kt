package org.ecangi.agent.iaaa.tools

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class MemoryToolsTest {
    private lateinit var tempFile: File
    private lateinit var memory: SovereignMemory
    private lateinit var remember: RememberNativeTool
    private lateinit var recall: RecallNativeTool
    private lateinit var forget: ForgetNativeTool

    @Before fun setup() {
        tempFile = File.createTempFile("tools_test", ".json")
        tempFile.delete()
        memory = SovereignMemory(MemoryStore(tempFile))
        remember = RememberNativeTool(memory)
        recall = RecallNativeTool(memory)
        forget = ForgetNativeTool(memory)
    }
    @After fun teardown() { tempFile.delete() }

    @Test fun recallWithAQuerySearchesEveryKindOfMemory() = runBlocking {
        memory.remember("insurance", "car insurance renews in March")
        val unified = RecallNativeTool(memory) { q ->
            org.ecangi.agent.iaaa.deepmemory.MemorySearch.search(q, memory.recallAll().map {
                org.ecangi.agent.iaaa.deepmemory.MemorySearch.Item(
                    org.ecangi.agent.iaaa.deepmemory.MemorySearch.Kind.NOTE, "${it.key}: ${it.value}", it.id) } +
                org.ecangi.agent.iaaa.deepmemory.MemorySearch.Item(
                org.ecangi.agent.iaaa.deepmemory.MemorySearch.Kind.PROJECT, "Project garage: sell the old car", "p1"))
        }
        val out = JSONObject(unified.execute(JSONObject().put("query", "car")))
        assertEquals("ok", out.getString("status"))
        assertEquals(0, out.getInt("count"))
        val kinds = (0 until out.getJSONArray("related").length()).map {
            out.getJSONArray("related").getJSONObject(it).getString("kind") }.toSet()
        assertEquals(setOf("note", "project"), kinds)
        val byKey = JSONObject(unified.execute(JSONObject().put("key", "insurance")))
        assertEquals(1, byKey.getInt("count"))
        assertFalse("without a search the old answer is unchanged",
            JSONObject(recall.execute(JSONObject().put("key", "insurance"))).has("related"))
    }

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
        // P5: one value per key — the newest one.
        assertEquals(1, out.getInt("count"))
        assertTrue(out.toString().contains("red"))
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
        val out = JSONObject(forget.execute(JSONObject().put("id", id)))
        assertEquals(1, out.getInt("removed"))
        assertEquals(0, JSONObject(recall.execute(JSONObject().put("key","x"))).getInt("count"))
    }

    @Test fun forgetByKeyRemovesAll() = runBlocking {
        remember.execute(JSONObject().put("key","k").put("value","1"))
        remember.execute(JSONObject().put("key","k").put("value","2"))
        val out = JSONObject(forget.execute(JSONObject().put("key","k")))
        assertEquals(1, out.getInt("removed"))   // P5: "1" was already replaced by "2"
    }

    @Test fun forgetMissingParamsReturnsError() = runBlocking {
        val out = JSONObject(forget.execute(JSONObject()))
        assertEquals("error", out.getString("status"))
    }

    /** Nothing in the memory is not nothing at all: saved pages lie in the library. */
    @Test fun anEmptyRecallPointsToTheLibrary() = runBlocking {
        remember.execute(JSONObject().put("key", "a").put("value", "1"))
        assertTrue("research_library" in JSONObject(recall.execute(JSONObject().put("query", "shipping"))).getString(
            "look_also"))
        assertFalse(JSONObject(recall.execute(JSONObject().put("key", "a"))).has("look_also"))
        assertFalse(JSONObject(recall.execute(JSONObject())).has("look_also"))
    }

    /** Free exam CG41, CG42 and OM2: another word for the same thing was answered with "nothing is saved". */
    @Test fun whenNoWordFitsTheLabelsOfWhatIsSavedAreNamed() = runBlocking {
        assertFalse(JSONObject(recall.execute(JSONObject().put("query", "my dog"))).has("labels_of_saved_notes"))
        memory.remember("pet", "Rex")
        memory.remember("insurance", "renews in March")
        val out = JSONObject(recall.execute(JSONObject().put("query", "my dog")))
        assertEquals(setOf("pet", "insurance"), (0..1).map { out.getJSONArray("labels_of_saved_notes").getString(it) }
            .toSet())
        assertFalse("labels only, not what the notes say", "Rex" in out.toString())
        assertFalse(JSONObject(recall.execute(JSONObject().put("key", "pet"))).has("labels_of_saved_notes"))
    }
}
