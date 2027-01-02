package org.ecangi.agent.iaaa.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class McpStoreTest {
    private val server = McpServer("s1", "Docs", "https://a.example.com/m", McpSource.CATALOG, McpCost.FREE, true,
        listOf(McpFixture("lookup", "{\"q\":\"x\"}", "answer")),
        listOf(ToolRecord("lookup", "d", "h1", "d1", true, false, FixtureResult.PASS, 5, "h1"),
        ToolRecord("w", "d", "h2", "d2", null, null)),
        9, "NETWORK")

    @Test fun everythingSurvivesAnEncodeDecodeRound() {
        assertEquals(listOf(server), McpStore.decode(McpStore.encode(listOf(server))))
    }

    @Test fun missingHintsStayMissing() {
        val back = McpStore.decode(McpStore.encode(listOf(server))).single().tools.last()
        assertNull(back.readOnlyHint); assertNull(back.destructiveHint); assertNull(back.verifiedHash)
    }

    @Test fun anUnknownSourceRowIsDroppedNotTrusted() {
        val text = McpStore.encode(listOf(server)).replace("CATALOG", "SOMETHING")
        assertTrue(McpStore.decode(text).isEmpty())
    }

    @Test fun anUnknownCostIsNotFree() {
        val text = McpStore.encode(listOf(server)).replace("\"cost\":\"FREE\"", "\"cost\":\"WHO_KNOWS\"")
        assertEquals(McpCost.UNKNOWN, McpStore.decode(text).single().cost)
    }

    @Test fun theFileStoresPutUpdateAndRemove() {
        val dir = File.createTempFile("mcp", "").also { it.delete(); it.mkdirs() }
        val store = McpStore(File(dir, "mcp_servers.json"))
        assertTrue(store.all().isEmpty())
        store.put(server); assertEquals(server, store.find("s1"))
        store.update("s1") { it.copy(ownerAutoRead = false) }; assertFalse(store.find("s1")!!.ownerAutoRead)
        assertNull(store.update("none") { it })
        store.remove("s1"); assertTrue(store.all().isEmpty())
    }

    @Test fun noSecretFieldExistsInTheFile() {
        assertFalse(McpStore.encode(listOf(server)).contains("token", ignoreCase = true))
    }
}
