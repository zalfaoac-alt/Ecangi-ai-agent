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
        Lessons.Tool(m).execute(JSONObject().put("lesson", "Answer memory questions in one sentence").put("owner_words", "جاوبني بجملة"))
        Lessons.Tool(m).execute(JSONObject().put("lesson", "Prefer Gmail for email").put("owner_words", "استعمل جيميل"))
        m.remember("favourite colour", "blue")
        val note = Lessons.note(m.recallAll())
        assertTrue(note, note.contains("] Answer memory questions in one sentence"))
        assertTrue(note, note.contains("] Prefer Gmail for email"))
        assertFalse(note, note.contains("blue"))
        assertTrue(note.contains("never about permissions or safety"))
    }

    @Test fun twoLessonsNeverReplaceEachOtherAndNothingIsKeptInATemporaryChat() = runBlocking {
        assertFalse(Lessons.key("Use short answers") == Lessons.key("Use tables for comparisons"))
        val m = memory()
        val out = withContext(org.ecangi.agent.cleanv2.TemporaryChat) { Lessons.Tool(m).execute(JSONObject().put("lesson", "Be brief always").put("owner_words", "كن مختصراً")) }
        assertEquals("error", JSONObject(out).getString("status"))
        assertTrue(m.recallAll().isEmpty())
        assertEquals("", Lessons.note(emptyList()))
    }

    private suspend fun learn(m: SovereignMemory, lesson: String, words: String, replaces: String? = null) =
        JSONObject(Lessons.Tool(m).execute(JSONObject().put("lesson", lesson).put("owner_words", words)
            .also { o -> replaces?.let { o.put("replaces", it) } }))

    @Test fun sharedPrefixLessonsNeverOverwrite() = runBlocking {   // GPT L4-F02
        val prefix = "For all professional reports prepared for the owner, "
        val a = prefix + "use tables for price comparisons."
        val b = prefix + "include the date of each verified source."
        check(a.take(48) == b.take(48))
        val m = memory()
        learn(m, a, "استعمل جداول"); learn(m, b, "اذكر التاريخ")
        val note = Lessons.note(m.recallAll())
        assertTrue(note, note.contains("price comparisons") && note.contains("date of each verified source"))
        assertEquals(2, m.recallAll().size)
        // Keys never carry digit runs that the memory's secret filter could take for an account number.
        assertTrue((1..200).all { Lessons.key("Lesson number $it").removePrefix(Lessons.PREFIX).all(Char::isLetter) })
    }

    @Test fun newConfirmedLessonSupersedesOppositeRuleAndKeepsHistory() = runBlocking {   // GPT L4-F03, L4-F04
        val m = memory()
        learn(m, "Summaries have exactly three points", "ثلاث نقاط")
        val old = m.recallAll().single()
        val out = learn(m, "Summaries have exactly five points", "خمس نقاط بدل ثلاث", replaces = "[" + Lessons.handle(old) + "]")
        assertEquals(1, out.getInt("replaced"))
        val note = Lessons.note(m.recallAll())
        assertTrue(note, note.contains("five points"))
        assertFalse(note, note.contains("three points"))
        assertTrue(m.trashed().any { it.key == old.key })
    }

    @Test fun olderRelevantLessonRemainsShownBeyondFifteen() = runBlocking {   // GPT L4-F05, L4-F06
        val m = memory()
        learn(m, "Never mention the calendar when he asks about his agenda", "لا تذكر التقويم")
        repeat(20) { learn(m, "Rule number $it about formatting answers carefully", "قاعدة $it") }
        val note = Lessons.note(m.recallAll())
        assertTrue(note, note.contains("Never mention the calendar when he asks about his agenda"))
    }

    @Test fun lessonPreservesOwnerWordsAndRefusesWithoutThem() = runBlocking {   // GPT L4-F07
        val m = memory()
        assertEquals("error", JSONObject(Lessons.Tool(m).execute(JSONObject().put("lesson", "Be brief always"))).getString("status"))
        learn(m, "Never mention the calendar", "لا تذكر التقويم إطلاقاً")
        val e = m.recallAll().single()
        assertTrue(e.value.contains("[owner: لا تذكر التقويم إطلاقاً]"))
        assertFalse(Lessons.note(m.recallAll()).contains("owner:"))
    }
}
