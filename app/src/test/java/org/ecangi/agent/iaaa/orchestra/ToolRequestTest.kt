package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.step
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.steps
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ToolRequestTest {
    private fun of(vararg rows: Any?) = ToolRequest.parse(JSONObject().put("steps", JSONArray(rows.toList())))

    @Test fun readsStepsAndWhichOnesFeedOthers() {
        val r = of(step("read the sales sheet", "sheets"), step("translate text"),
            step("send a summary", after = listOf(1, 2)))!!
        assertEquals(listOf("sheets", "", ""), r.steps.map { it.topic })
        assertEquals(setOf(1, 2), r.feeding)
        assertFalse(r.onPhoneOnly)
    }

    @Test fun malformedInputIsRefusedWholeNeverPartlyUsed() {
        val bad = listOf(of(), of("text"), of(step("ok need"), step("x")), of(step("ابحث عن أداة")),
            of(step("n".repeat(ToolRequest.MAX_NEED + 1))), of(step("find").put("send_to", "a")),
            of(step("find").put("need", 7)), of(step("find").put("after", "1")),
            of(*Array(ToolRequest.MAX_STEPS + 1) { step("find a tool") }),
            ToolRequest.parse(steps("find").put("extra", 1)),
            ToolRequest.parse(steps("find").put("on_phone_only", "yes")),
            ToolRequest.parse(JSONObject()))
        bad.forEachIndexed { i, r -> assertNull("case $i", r) }
    }

    @Test fun aStepCanOnlyWaitForAnEarlierOne() {
        assertNull(of(step("first thing", after = listOf(1))))
        assertNull(of(step("first thing", after = listOf(2)), step("second thing")))
        assertNull(of(step("first thing"), step("second thing", after = listOf(0))))
        assertNotNull(of(step("first thing"), step("second thing", after = listOf(1, 1))))
    }

    @Test fun theCardTextIsExactlyWhatWouldLeaveThePhone() {
        val args = JSONObject().put("steps", JSONArray(listOf(step("translate a file", "translation"),
            step("use password: hunter22 to open archive"))))
        val sent = ToolRequest.parse(args)!!.steps
        assertEquals("translate a file [translation]\n" + sent[1].need, ToolRequest.outgoing(args))
        assertFalse(ToolRequest.outgoing(args).contains("hunter22"))
        assertEquals("", ToolRequest.outgoing(args.put("on_phone_only", true)))
        assertEquals("", ToolRequest.outgoing(JSONObject()))
    }
}
