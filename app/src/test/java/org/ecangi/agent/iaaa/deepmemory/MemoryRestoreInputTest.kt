package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MemoryRestoreInputTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun malformedLaterStoreCannotBeAcceptedAfterAnEarlierValidOne() {
        val root = JSONObject("""{"format":"eagle-memory","version":1,"facts":[{"id":"f","text":"new value"}]}""")
        listOf("sessions" to JSONArray().put(JSONObject().put("id", "s")),
            "projects" to JSONArray().put(JSONObject().put("entries", "malformed")),
            "summaries" to JSONObject().put("s", "not a summary record")).forEach { (name, value) ->
            val bad = JSONObject(root.toString()).put(name, value)
            assertThrows(Exception::class.java) { MemoryRestoreInput.parse(bad.toString()) }
        }
        assertEquals(1, MemoryRestoreInput.parse(root.toString()).facts.length())
    }

    @Test fun missingLegacyCategoryIsNotInventedAndUnknownFormatsDoNotRestore() {
        assertTrue(MemoryRestoreInput.parse("""{"format":"eagle-memory","sessions":[]}""").empty)
        assertThrows(IllegalArgumentException::class.java) {
            MemoryRestoreInput.parse("""{"format":"eagle-memory","version":77,"sessions":[]}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            MemoryRestoreInput.parse("""{"format":"eagle-memory","facts":[{"id":"x","text":"A"},{"id":"x","text":"B"}]}""")
        }
    }

    @Test fun summaryFailureCannotReturnAMergedCount() {
        val blocker = File(tmp.root, "not-a-dir").apply { writeText("blocked") }
        val store = SessionSummaries(File(blocker, "summaries.json"))
        val incoming = JSONObject("""{"s":{"covered":1,"text":"not actually saved"}}""")
        assertThrows(SecureJson.Damaged::class.java) { store.mergeFrom(incoming) }
        assertNull(store.get("s"))
    }
}
