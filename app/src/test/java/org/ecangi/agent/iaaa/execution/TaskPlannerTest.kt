package org.ecangi.agent.iaaa.execution

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class TaskPlannerTest {
    private val query = JSONObject("""{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}""")
    private val file = JSONObject("""{"type":"object","properties":{"filename":{"type":"string"},"content":{"type":"string"}},
        "required":["filename","content"],"additionalProperties":false}""")
    private val offered = mapOf("web_search" to query, "read_web_page" to JSONObject(), "save_to_file" to file,
        "dial" to JSONObject())

    @Test fun aGoodPlanIsAccepted() {
        val r = TaskPlanner.check("""{"goal":"قارن 3 تلفونات","steps":[
            {"title":"ابحث","tool":"web_search","args":{"query":"best phones 2026"},"check":"results found"},
            {"title":"احفظ","tool":"save_to_file","args":{"filename":"phones.md","content":"# Phones"},"check":"file saved"}]}""", offered)
        val ok = r as TaskPlanner.Result.Ok
        assertEquals(2, ok.steps.size); assertEquals("web_search", ok.steps[0].tool)
        assertTrue(ok.steps[0].args.contains("best phones"))
    }

    @Test fun unknownOrUnofferedToolsAndMissingChecksAreRejectedWithReasons() {
        val r = TaskPlanner.check("""{"goal":"x","steps":[
            {"title":"a","tool":"delete_everything","args":{},"check":"c"},
            {"title":"b","tool":"screen_tap","args":{},"check":"c"},
            {"title":"c","tool":"web_search","args":"q","check":"c"},
            {"title":"d","tool":"web_search","args":{}}]}""", offered + ("delete_everything" to JSONObject()))
        val reasons = (r as TaskPlanner.Result.Rejected).reasons
        assertEquals(4, reasons.size)
        assertTrue(reasons[0].contains("not cleared")); assertTrue(reasons[1].contains("not available"))
        assertTrue(reasons[2].contains("JSON object")); assertTrue(reasons[3].contains("no check"))
    }

    @Test fun emptyPlansAndNonJsonAreRejectedAndALongPlanIsNot() {
        assertTrue(TaskPlanner.check("I will do it", offered) is TaskPlanner.Result.Rejected)
        assertTrue(TaskPlanner.check("""{"goal":"x","steps":[]}""", offered) is TaskPlanner.Result.Rejected)
        val many = (1..60).joinToString(",") { """{"title":"s$it","tool":"web_search","args":{"query":"q$it"},"check":"c"}""" }
        assertTrue(TaskPlanner.check("""{"goal":"x","steps":[$many]}""", offered) is TaskPlanner.Result.Ok)
    }

    @Test fun theInstructionsListOnlyClearedTools() {
        val text = TaskPlanner.instructions(mapOf("web_search" to "search", "mystery" to "??"))
        assertTrue(text.contains("web_search")); assertFalse(text.contains("mystery"))
    }

    @Test fun overlongArgumentsAreRejectedNotCut() {
        val big = "x".repeat(5000)
        assertTrue(TaskPlanner.check("""{"goal":"g","steps":[{"title":"a","tool":"web_search","args":{"query":"$big"},"check":"c"}]}""", offered)
            is TaskPlanner.Result.Rejected)
    }

    /** GPT G28-01: he approved plans whose step could only fail. */
    @Test fun aStepWhoseArgumentsCannotRunIsRefusedBeforeHeIsAsked() {
        fun refused(tool: String, args: String) = (TaskPlanner.check(
            """{"goal":"g","steps":[{"title":"a","tool":"$tool"$args,"check":"c"}]}""", offered) as? TaskPlanner.Result.Rejected)?.reasons?.single()
        assertTrue(refused("save_to_file", ""","args":{"filename":"a.md"}""")!!.contains("\"content\" is required"))
        assertTrue(refused("save_to_file", "")!!.contains("\"filename\" is required"))
        assertTrue(refused("save_to_file", ""","args":{"filename":"a.md","content":"x","name":"b"}""")!!.contains("only filename, content"))
        assertTrue(refused("web_search", ""","args":{"query":["a","b"]}""")!!.contains("single string"))
        assertTrue(refused("web_search", ""","args":{"query":null}""")!!.contains("\"query\" is required"))
        assertNull(refused("save_to_file", ""","args":{"filename":"a.md","content":"x"}"""))
    }
}
