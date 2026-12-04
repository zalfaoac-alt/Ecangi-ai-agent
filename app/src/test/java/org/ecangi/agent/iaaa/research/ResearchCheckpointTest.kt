package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.spec.SecretKeySpec

class ResearchCheckpointTest {
    @get:Rule val folder = TemporaryFolder()
    @Before fun init() {
        DeviceKey.resetForTests()
        DeviceKey.override = { SecretKeySpec(ByteArray(32) { 20 }, "AES") }
    }
    @After fun reset() { DeviceKey.override = null; DeviceKey.resetForTests() }

    @Test fun privateOrUnidentifiedTurnCreatesNoCheckpoint() {
        val dir = folder.newFolder()
        assertNull(ResearchCheckpoint.forTurn(dir, "session", "turn", true))
        assertNull(ResearchCheckpoint.forTurn(dir, "session", null, false))
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test fun authenticatedCheckpointHasScopeBindingAndExpiry() {
        val dir = folder.newFolder()
        var clock = 1000L
        val same = ResearchCheckpoint.make(dir, "session", "turn", false) { clock }!!
        val other = ResearchCheckpoint.make(dir, "other", "turn", false) { clock }!!
        ResearchProgress(same, "binding", ResearchProgress.Work("public synthetic query", "goal", 1, 1)).save()
        assertTrue(same.hasSaved())
        assertFalse(other.hasSaved())
        assertThrows(ResearchCheckpoint.Unavailable::class.java) { same.load("different question") }
        val blob = dir.walkTopDown().single { it.isFile }.readBytes()
        assertTrue(MemoryCrypto.isSealed(blob))
        assertFalse(blob.toString(Charsets.UTF_8).contains("public synthetic query"))
        clock += ResearchCheckpoint.MAX_AGE + 1
        assertFalse(same.hasSaved())
        assertThrows(ResearchCheckpoint.Unavailable::class.java) { same.load("binding") }
    }

    @Test fun invalidOrUnreadableBytesNeverStartFreshUnderSameIdentity() {
        val dir = folder.newFolder()
        val same = ResearchCheckpoint.forTurn(dir, "session", "turn", false)!!
        ResearchProgress(same, "binding", ResearchProgress.Work("", null, 1, 1)).save()
        val file = dir.walkTopDown().single { it.isFile }
        file.writeText("damaged")
        assertFalse(same.hasSaved())
        assertThrows(ResearchCheckpoint.Unavailable::class.java) { same.load("binding") }
        assertEquals("damaged", file.readText())
    }
    @Test fun expiredCheckpointDiscardsEvidenceButCannotRestartTheOldTurn() = kotlinx.coroutines.runBlocking {
        val dir = folder.newFolder()
        var now = 1000L
        val handle = ResearchCheckpoint.make(dir, "session", "expired", false) { now }!!
        ResearchProgress(handle, "bound", ResearchProgress.Work("private fixture phrase", "goal", 1, 1)).save()
        assertFalse(handle.expireToMarker())
        now += ResearchCheckpoint.MAX_AGE + 1
        assertTrue(handle.expireToMarker())
        val file = dir.walkTopDown().single { it.isFile }
        val marker = org.json.JSONObject(org.ecangi.agent.iaaa.deepmemory.SecureJson.decode(file.readBytes()))
        assertTrue(marker.getBoolean("retired"))
        assertFalse(marker.has("remaining"))
        assertFalse(marker.toString().contains("private fixture phrase"))
        assertFalse(handle.hasSaved())
        assertTrue(runCatching { handle.load("bound") }.exceptionOrNull() is ResearchCheckpoint.Unavailable)
        assertFalse(handle.expireToMarker())
    }

}
