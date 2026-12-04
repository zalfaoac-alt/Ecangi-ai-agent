package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class MemoryBackupManifestTest {
    private val id = UUID.fromString("ed28100a-c422-4f9c-ab3c-705dc46b5378")
    private fun fixture() = MemoryBackupManifest.build(id, 7, JSONArray().put(JSONObject().put("b", "bé").put("a", 3)),
        JSONObject().put("chat", JSONObject().put("covered", 2).put("text", "سلام")), JSONArray(), JSONArray())

    @Test fun secretsAreMaskedInEveryPortableSectionWithoutChangingLiveValues() {
        val marker = "synthetic-secret-token-for-test"
        val input = JSONObject().put("text", "password: $marker").put("id", "stable-id")
        val array = JSONArray().put(input)
        val root = MemoryBackupManifest.build(id, 9, array, JSONObject().put("chat", input), array, array)
        assertFalse(root.toString().contains(marker))
        assertTrue(input.getString("text").contains(marker))
        assertEquals("stable-id", root.getJSONArray("facts").getJSONObject(0).getString("id"))
        assertTrue(root.getJSONObject("summaries").getJSONObject("chat").getString("text").contains("•••"))
        assertNotNull(MemoryBackupManifest.read(root.toString(), encrypted = true))
    }

    @Test fun inventoryNamesOnlyFourSectionsAndChecksTheirContents() {
        val original = fixture()
        val manifest = original.getJSONObject("manifest")
        assertEquals(id.toString(), manifest.getString("generation"))
        val sections = manifest.getJSONObject("sections")
        assertEquals(setOf("facts", "summaries", "sessions", "projects"), sections.keys().asSequence().toSet())
        assertEquals(1, sections.getJSONObject("facts").getInt("count"))
        assertEquals(0, sections.getJSONObject("projects").getInt("count"))
        assertEquals(original.toString(), MemoryBackupManifest.read(original.toString(), encrypted = true).toString())
        original.getJSONArray("facts").getJSONObject(0).put("b", "changed without updating manifest")
        assertThrows(IllegalArgumentException::class.java) { MemoryBackupManifest.read(original.toString(), encrypted = true) }
    }

    @Test fun fieldOrderingDoesNotChangeManifestAndNewPlaintextIsRejected() {
        val original = fixture()
        original.getJSONArray("facts").put(0, JSONObject().put("a", 3).put("b", "bé"))
        assertNotNull(MemoryBackupManifest.read(original.toString(), encrypted = true))
        assertThrows(IllegalArgumentException::class.java) { MemoryBackupManifest.read(original.toString(), encrypted = false) }
        original.put("tasks", JSONArray())
        assertThrows(IllegalArgumentException::class.java) { MemoryBackupManifest.read(original.toString(), encrypted = true) }
    }

    @Test fun legacyEncryptedOrReadableV1RemainImportableAndJsonMustBeComplete() {
        val old = """{"format":"eagle-memory","version":1,"facts":[]}"""
        assertNotNull(MemoryBackupManifest.read(old, encrypted = false))
        assertNotNull(MemoryBackupManifest.read(old, encrypted = true))
        assertTrue(runCatching { MemoryBackupManifest.read(old + "trailing", encrypted = false) }.isFailure)
        assertTrue(runCatching { MemoryBackupManifest.read("""{"format":"eagle-memory","version":3}""", true) }.isFailure)
    }
}
