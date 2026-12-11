package org.ecangi.agent.iaaa.cognitive

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class LessonsTest {
    private fun memory() = SovereignMemory(MemoryStore(Files.createTempDirectory("mem").resolve("m.json").toFile()))

    @Test fun aCorrectionIsKeptAndComesBackAsARuleInEveryConversation() = runBlocking {
        val m = memory()
        Lessons.Tool(m).execute(JSONObject().put("lesson", "Answer memory questions in one sentence"))
        Lessons.Tool(m).execute(JSONObject().put("lesson", "Prefer Gmail for email"))
        m.remember("favourite colour", "blue")
        val note = Lessons.note(m.recallAll())
        assertTrue(note, note.contains("- Answer memory questions in one sentence"))
        assertTrue(note, note.contains("- Prefer Gmail for email"))
        assertFalse(note, note.contains("blue"))
        assertTrue(note.contains("never about permissions or safety"))
    }

    @Test fun twoLessonsNeverReplaceEachOtherAndNothingIsKeptInATemporaryChat() = runBlocking {
        assertFalse(Lessons.key("Use short answers") == Lessons.key("Use tables for comparisons"))
        val m = memory()
        val out = withContext(org.ecangi.agent.cleanv2.TemporaryChat) { Lessons.Tool(m).execute(JSONObject().put("lesson", "Be brief always")) }
        assertEquals("error", JSONObject(out).getString("status"))
        assertTrue(m.recallAll().isEmpty())
        assertEquals("", Lessons.note(emptyList()))
    }
}
