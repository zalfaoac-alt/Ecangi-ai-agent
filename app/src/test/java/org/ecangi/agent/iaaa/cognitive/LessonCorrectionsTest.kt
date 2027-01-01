package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LessonCorrectionsTest {
    private val tools = setOf(Lessons.NAME, "remember")
    private fun reply(instruction: String?) = """{"mode":"chat","answer":"ok","citations":[],"claimed_actions":[],""" +
        """"apps":[],"current":false,"language":"en"""" + (instruction?.let { ""","instruction":"$it"""" } ?: "") + "}"
    private fun lesson(output: String) = ToolExecutionRecord("1", Lessons.NAME, true, output)
    private val savedStated = lesson("""{"status":"saved","key":"lesson: abcdefghjkmnpqrs","basis":"stated"}""")
    private val savedInferred = lesson("""{"status":"saved","key":"lesson: abcdefghjkmnpqrs","basis":"inferred"}""")

    @Test fun aStandingInstructionWithNoLessonIsSentBackOnce() {
        val sent = mutableSetOf<String>()
        val first = LessonCorrections.next(reply("standing"), emptyList(), tools, sent)
        assertEquals(LessonCorrections.MISSING_TEXT, first)
        assertNull(LessonCorrections.next(reply("standing"), emptyList(), tools, sent))
        // A refused call (missing basis) does not count as kept.
        val refused = lesson("""{"status":"error","reason":"basis is required"}""")
        assertEquals(LessonCorrections.MISSING_TEXT,
            LessonCorrections.next(reply("standing"), listOf(refused), tools, mutableSetOf()))
    }

    @Test fun aKeptOrCancelledLessonSatisfiesAStandingInstruction() {
        assertNull(LessonCorrections.next(reply("standing"), listOf(savedStated), tools, mutableSetOf()))
        val cancelled = lesson("""{"status":"cancelled","cancelled":1}""")
        assertNull(LessonCorrections.next(reply("standing"), listOf(cancelled), tools, mutableSetOf()))
    }

    @Test fun aStatedLessonWithoutAStandingInstructionIsSentBackWithItsId() {
        for (said in listOf("none", "this_request")) {
            val sent = mutableSetOf<String>()
            val message = LessonCorrections.next(reply(said), listOf(savedStated), tools, sent)
            assertTrue(message, message!!.contains("[abcdefgh]") && message.contains("action cancel"))
            assertNull(LessonCorrections.next(reply(said), listOf(savedStated), tools, sent))
        }
        assertNull(LessonCorrections.next(reply("none"), listOf(savedInferred), tools, mutableSetOf()))
    }

    @Test fun nothingIsCheckedWithoutTheFieldOrTheTool() {
        assertNull(LessonCorrections.next(reply(null), emptyList(), tools, mutableSetOf()))
        assertNull(LessonCorrections.next(reply("sometimes"), emptyList(), tools, mutableSetOf()))
        assertNull(LessonCorrections.next(reply("standing"), emptyList(), setOf("remember"), mutableSetOf()))
        assertNull(LessonCorrections.next("plain text, not an envelope", emptyList(), tools, mutableSetOf()))
        assertNull(LessonCorrections.next(reply("none"), emptyList(), tools, mutableSetOf()))
    }

    @Test fun aFailedTransportCannotProveTheLessonWasSaved() {
        val failed = savedStated.copy(transportSuccess = false)
        assertEquals(LessonCorrections.MISSING_TEXT,
            LessonCorrections.next(reply("standing"), listOf(failed), tools, mutableSetOf()))
    }

}
