package org.ecangi.agent.iaaa.execution

import org.junit.Assert.*
import org.junit.Test

class TaskPlannerTest {
    private val offered = setOf("web_search", "read_web_page", "save_to_file", "dial")

    @Test fun aGoodPlanIsAccepted() {
        val r = TaskPlanner.check("""{"goal":"قارن 3 تلفونات","steps":[
            {"title":"ابحث","tool":"web_search","args":{"query":"best phones 2026"},"check":"results found"},
            {"title":"احفظ","tool":"save_to_file","args":{"name":"phones.md"},"check":"file saved"}]}""", offered)
        val ok = r as TaskPlanner.Result.Ok
        assertEquals(2, ok.steps.size); assertEquals("web_search", ok.steps[0].tool)
        assertTrue(ok.steps[0].args.contains("best phones"))
    }

    @Test fun unknownOrUnofferedToolsAndMissingChecksAreRejectedWithReasons() {
        val r = TaskPlanner.check("""{"goal":"x","steps":[
            {"title":"a","tool":"delete_everything","args":{},"check":"c"},
            {"title":"b","tool":"screen_tap","args":{},"check":"c"},
            {"title":"c","tool":"web_search","args":"q","check":"c"},
            {"title":"d","tool":"web_search","args":{}}]}""", offered + "delete_everything")
        val reasons = (r as TaskPlanner.Result.Rejected).reasons
        assertEquals(4, reasons.size)
        assertTrue(reasons[0].contains("not cleared")); assertTrue(reasons[1].contains("not available"))
        assertTrue(reasons[2].contains("JSON object")); assertTrue(reasons[3].contains("no check"))
    }

    @Test fun emptyOrOversizedPlansAndNonJsonAreRejected() {
        assertTrue(TaskPlanner.check("I will do it", offered) is TaskPlanner.Result.Rejected)
        assertTrue(TaskPlanner.check("""{"goal":"x","steps":[]}""", offered) is TaskPlanner.Result.Rejected)
        val many = (1..21).joinToString(",") { """{"title":"s$it","tool":"web_search","args":{},"check":"c"}""" }
        assertTrue(TaskPlanner.check("""{"goal":"x","steps":[$many]}""", offered) is TaskPlanner.Result.Rejected)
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
}
