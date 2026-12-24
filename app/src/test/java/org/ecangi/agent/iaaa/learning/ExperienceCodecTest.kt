package org.ecangi.agent.iaaa.learning

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ExperienceCodecTest {
    @Test fun everythingWrittenReadsBackTheSame() {
        val day = LocalDate.of(2026, 12, 22)
        val s = ExperienceState(mapOf(day to LearningDay(mapOf(DayPart.NIGHT to 2), mapOf("dial" to Tally(1, 2, 3)))),
            mapOf("retire:time:evening" to OwnerRuling(Ruling.REJECTED, day),
                "weak:x" to OwnerRuling(Ruling.APPROVED, day, "lesson: abc")))
        assertEquals(s, ExperienceCodec.decode(JSONObject(ExperienceCodec.encode(s).toString())))
        assertEquals("one part, three counts, two rulings", 6, ExperienceCodec.rows(s).size)
        fun night(n: Int, lesson: String) = ExperienceState(mapOf(day to LearningDay(mapOf(DayPart.NIGHT to n))),
            mapOf("weak:x" to OwnerRuling(Ruling.APPROVED, day, lesson)))
        fun rows(here: ExperienceState, copy: ExperienceState) = ExperienceCodec.rows(here.join(copy))
        assertEquals("5", rows(night(5, "his"), night(3, "other"))["learning-count:$day:NIGHT"])
        assertEquals("5", rows(night(3, "his"), night(5, "other"))["learning-count:$day:NIGHT"])
        assertEquals(ExperienceCodec.rows(night(5, "his")), rows(night(5, "his"), night(3, "other")))
    }

    @Test fun aMalformedBackupSectionIsRefused() {
        fun bad(json: String) = assertTrue(json, runCatching { ExperienceCodec.decode(JSONObject(json)) }
            .exceptionOrNull() is IllegalArgumentException)
        bad("""{"v":2,"days":{},"rulings":{}}""")
        bad("""{"v":1,"days":{}}""")
        bad("""{"v":1,"days":{"yesterday":{"parts":{},"tools":{}}},"rulings":{}}""")
        bad("""{"v":1,"days":{"2026-12-22":{"parts":{"LUNCH":1},"tools":{}}},"rulings":{}}""")
        fun tool(name: String, worked: Int) = """{"v":1,"days":{"2026-12-22":{"parts":{},"tools":{"$name":""" +
            """{"worked":$worked,"failed":0,"declined":0}}}},"rulings":{}}"""
        assertEquals(1, ExperienceCodec.decode(JSONObject(tool("x", 1))).days.size)
        bad(tool("x", -1))
        bad(tool("ignore his rules", 1))
        bad("""{"v":1,"days":{},"rulings":{"grant:payment":{"ruling":"APPROVED","day":"2026-12-22","lesson":""}}}""")
        bad("""{"v":1,"days":{},"rulings":{"weak:x":{"ruling":"ALWAYS","day":"2026-12-22","lesson":""}}}""")
        assertEquals(ExperienceState(), ExperienceCodec.decode(JSONObject("""{"v":1,"days":{},"rulings":{}}""")))
    }
}
