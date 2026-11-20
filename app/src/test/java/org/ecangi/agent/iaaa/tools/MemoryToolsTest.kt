package org.ecangi.agent.iaaa.tools

import kotlinx.coroutines.runBlocking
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

    @Before fun setup() {
        tempFile = File.createTempFile("tools_test", ".json")
        tempFile.delete()
        memory = SovereignMemory(MemoryStore(tempFile), maxEntries = 100)
        remember = RememberNativeTool(memory)
        recall = RecallNativeTool(memory)
        forget = ForgetNativeTool(memory)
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
        val out = JSONObject(forget.execute(JSONObject().put("id", id)))
        assertEquals(1, out.getInt("removed"))
        assertEquals(0, JSONObject(recall.execute(JSONObject().put("key","x"))).getInt("count"))
    }

    @Test fun forgetByKeyRemovesAll() = runBlocking {
        remember.execute(JSONObject().put("key","k").put("value","1"))
        remember.execute(JSONObject().put("key","k").put("value","2"))
        val out = JSONObject(forget.execute(JSONObject().put("key","k")))
        assertEquals(2, out.getInt("removed"))
    }

    @Test fun forgetMissingParamsReturnsError() = runBlocking {
        val out = JSONObject(forget.execute(JSONObject()))
        assertEquals("error", out.getString("status"))
    }
}
