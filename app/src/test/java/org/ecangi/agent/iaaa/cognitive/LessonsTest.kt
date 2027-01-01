package org.ecangi.agent.iaaa.cognitive

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class LessonsTest {
    /** A rule he stated for good (scope and basis are required, Dec 21 2026). */
    private fun standing(lesson: String) =
        JSONObject().put("lesson", lesson).put("scope", "standing").put("basis", "stated")

    private fun memory() = SovereignMemory(MemoryStore(Files.createTempDirectory("mem").resolve("m.json").toFile()))

    /** Runs the tool inside a turn whose owner message is [said], as ChatTurn does. */
    private suspend fun learn(m: SovereignMemory, lesson: String, said: String, replaces: String? = null) =
        JSONObject(withContext(PhoneIntents.Owner(said)) {
            Lessons.Tool(m).execute(standing(lesson).also { o -> replaces?.let { o.put("replaces", it) } })
        })

    @Test fun aCorrectionIsKeptAndComesBackAsARuleInEveryConversation() = runBlocking {
        val m = memory()
        learn(m, "Answer memory questions in one sentence", "جاوبني بجملة واحدة")
        learn(m, "Prefer Gmail for email", "استعمل جيميل")
        m.remember("favourite colour", "blue")
        val note = Lessons.note(m.recallAll())
        assertTrue(note, note.contains("] Answer memory questions in one sentence"))
        assertTrue(note, note.contains("] Prefer Gmail for email"))
        assertFalse(note, note.contains("blue"))
        assertTrue(note.contains("never about permissions or safety"))
    }

    @Test fun nothingIsKeptInATemporaryChatOrWithoutAnOwnerMessage() = runBlocking {   // GPT L4-F09
        assertFalse(Lessons.key("Use short answers") == Lessons.key("Use tables for comparisons"))
        val m = memory()
        val temp = withContext(org.ecangi.agent.cleanv2.TemporaryChat + PhoneIntents.Owner("كن مختصراً")) {
            Lessons.Tool(m).execute(standing("Be brief always")) }
        assertEquals("error", JSONObject(temp).getString("status"))
        val noOwner = Lessons.Tool(m).execute(standing("Be brief always"))
        assertEquals("error", JSONObject(noOwner).getString("status"))
        assertTrue(m.recallAll().isEmpty())
        assertEquals("", Lessons.note(emptyList()))
    }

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

    @Test fun newConfirmedLessonSupersedesExactlyTheNamedRuleAndKeepsHistory() = runBlocking {   // GPT L4-F03, L4-F04
        val m = memory()
        learn(m, "Summaries have exactly three points", "ثلاث نقاط")
        learn(m, "Use metric units", "بالكيلو")
        val old = m.recallAll().first { it.value.startsWith("Summaries") }
        // A partial or unknown id replaces nothing and saves nothing.
        assertEquals("error", learn(m, "Summaries have exactly five points", "خمس",
            replaces = Lessons.handle(old).take(4)).getString("status"))
        assertEquals("error", learn(m, "Summaries have exactly five points", "خمس",
            replaces = "zzzzzzzz").getString("status"))
        assertEquals(2, m.recallAll().size)
        val out = learn(m, "Summaries have exactly five points", "خمس نقاط بدل ثلاث",
            replaces = "[" + Lessons.handle(old) + "]")
        assertEquals(1, out.getInt("replaced"))
        val note = Lessons.note(m.recallAll())
        assertTrue(note, note.contains("five points") && note.contains("metric units"))
        assertFalse(note, note.contains("three points"))
        assertTrue(m.trashed().any { it.key == old.key })
    }

    @Test fun olderLessonsBeyondTheBudgetArePointedTo() = runBlocking {   // GPT L4-F05, L4-F06
        val m = memory()
        learn(m, "Never mention the calendar when he asks about his agenda", "لا تذكر التقويم")
        repeat(20) { learn(m, "Rule number $it about formatting answers carefully", "قاعدة $it") }
        val note = Lessons.note(m.recallAll())
        assertTrue(note, note.contains("Never mention the calendar when he asks about his agenda"))
        val many = (1..60).map { SovereignMemory.Entry("id$it", Lessons.key("r$it"), "Rule $it " + "x".repeat(250),
            it.toLong()) }
        val big = Lessons.note(many)
        assertTrue(big.length < Lessons.BUDGET + 600)
        assertTrue(big, big.contains("older lessons are not listed here; call recall"))
    }

    @Test fun lessonKeepsTheOwnersRealMessageNotModelWords() = runBlocking {   // GPT L4-F07
        val m = memory()
        val out = withContext(PhoneIntents.Owner("لا تذكر التقويم إطلاقاً")) {
            Lessons.Tool(m).execute(standing("Never mention the calendar").put("owner_words",
                "invented by the model")) }
        assertEquals("saved", JSONObject(out).getString("status"))
        val e = m.recallAll().single()
        assertTrue(e.value, e.value.contains("[owner: لا تذكر التقويم إطلاقاً]"))
        assertFalse(e.value.contains("invented by the model"))
        assertFalse(Lessons.note(m.recallAll()).contains("owner:"))
    }
}
