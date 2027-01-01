package org.ecangi.agent.iaaa.documents

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SlidePlanTest {
    private fun request(blocks: String, title: String = "خطة المتجر") = DocumentRequest.parse(JSONObject()
        .put("format", "pptx").put("title", title).put("content", JSONObject("""{"blocks":[$blocks]}""")))

    @Test fun headingsStartSlidesAndATableGetsItsOwn() {
        val slides = SlidePlan.of(request("""{"type":"heading","text":"الهدف","level":1},
            {"type":"bullets","items":["زبائن","أرباح"]},
            {"type":"table","header":["شهر","مبيعات"],"rows":[["1",500]]},{"type":"heading","text":"Next","level":2},
            {"type":"heading","text":"small","level":4},{"type":"paragraph","text":"one\ntwo"}"""))
        assertEquals(listOf("خطة المتجر", "الهدف", "الهدف", "Next"), slides.map { it.title })
        assertEquals(listOf(true, true), slides[1].lines.map { it.bullet })
        assertEquals(2, slides[2].table?.allRows?.size)
        assertEquals(listOf("small", "one", "two"), slides[3].lines.map { it.text })
    }

    @Test fun tooMuchTextGoesOnUnderTheSameTitleAndNothingIsLost() {
        val items = (1..20).map { "point $it" }
        val quoted = items.joinToString(",") { "\"$it\"" }
        val slides = SlidePlan.of(request("""{"type":"heading","text":"T"},{"type":"bullets","items":[$quoted]}"""))
        assertEquals(listOf(8, 8, 4), slides.drop(1).map { it.lines.size })
        assertEquals(items, slides.flatMap { it.lines }.map { it.text })
        assertTrue(slides.drop(1).all { it.title == "T" })
        val long = "x".repeat(200)
        val wide = SlidePlan.of(request("""{"type":"bullets","items":["$long","$long","$long"]}"""))
        assertEquals(listOf(2, 1), wide.drop(1).map { it.lines.size })
    }

    @Test fun whatCannotFitOnASlideIsRefusedBeforeAnythingIsWritten() {
        listOf("""{"type":"paragraph","text":"${"x".repeat(401)}"}""", """{"type":"paragraph","text":" "}""",
            """{"type":"table","rows":[[1,2,3,4,5,6,7,8,9]]}""").forEach {
            assertThrows(IllegalArgumentException::class.java) { request(it) }
        }
    }
}
