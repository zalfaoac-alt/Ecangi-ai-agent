package org.ecangi.agent.iaaa.execution

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

class GoalPlannerTest {
    private val offered = listOf("web_search", "read_web_page", "save_to_file").associateWith { JSONObject() }
    private fun task(goal: String, after: String = "[]", priority: String = "normal", tool: String = "web_search") =
        """{"goal":"$goal","priority":"$priority","after":$after,"steps":[{"title":"t","tool":"$tool","args":{},"check":"c"}]}"""
    private fun plan(vararg tasks: String, extra: String = "") = """{"goal":"Finance file"$extra,"tasks":[${tasks.joinToString(",")}]}"""

    @Test fun aGoalBecomesLinkedTasks() {
        val r = GoalPlanner.check(plan(task("collect"), task("compare", "[1]", "high"),
            task("save", "[1,2]", tool = "save_to_file"),
            extra = ""","deadline":"2026-12-31""""), offered, ZoneId.of("UTC")) as GoalPlanner.Result.Ok
        assertEquals(3, r.items.size)
        assertEquals(listOf(0), r.items[1].after); assertEquals(TaskOrder.HIGH, r.items[1].priority)
        assertEquals(listOf(0, 1, 2), GoalPlanner.creationOrder(r.items))
        assertEquals(java.time.Instant.parse("2026-12-31T23:59:00Z").toEpochMilli(), r.deadline)
    }

    @Test fun creationFollowsTheLinksNotTheListOrder() {
        val r = GoalPlanner.check(plan(task("second", "[2]"), task("first")), offered) as GoalPlanner.Result.Ok
        assertEquals(listOf(1, 0), GoalPlanner.creationOrder(r.items))
    }

    @Test fun badPlansAreRefusedWithReasons() {
        fun reasons(raw: String) = (GoalPlanner.check(raw,
            offered) as GoalPlanner.Result.Rejected).reasons.joinToString(" ")
        assertTrue(reasons(plan(task("a", "[2]"), task("b", "[1]"))).contains("loop"))
        assertTrue(reasons(plan(task("a", "[1]"))).contains("other task numbers"))
        assertTrue(reasons(plan(task("a", "[5]"))).contains("other task numbers"))
        assertTrue(reasons(plan(task("a", tool = "delete_everything"))).contains("Task 1"))
        assertTrue(reasons(plan(task("a"), extra = ""","deadline":"next week"""")).contains("deadline"))
        assertTrue(reasons("""{"goal":"x","tasks":[]}""").contains("at least one task"))
        assertTrue(reasons("not json").contains("JSON"))
    }

    @Test fun aGoalCannotBeAStepInsideATask() {
        assertNull(ExecutionPolicy.levelOf("goal_plan"))
    }

    @Test fun replanningKeepsTheGoalId() {
        val r = GoalPlanner.check(plan(task("again"), extra = ""","goal_id":"abcd-1234-efgh""""), offered) as GoalPlanner.Result.Ok
        assertEquals("abcd-1234-efgh", r.goalId)
    }

    private fun deadline(value: String) = (GoalPlanner.check(plan(task("a"), extra = ""","deadline":$value"""), offered,
        ZoneId.of("Asia/Beirut")) as? GoalPlanner.Result.Ok)?.let {
            it.deadline?.let(Instant::ofEpochMilli)?.toString() ?: "none" }

    /** GPT G26-01: the hour and the zone he gave were cut off, and the goal ended hours later than he said. */
    @Test fun theDeadlineKeepsTheHourAndZoneHeGave() {
        assertEquals("2026-12-31T21:59:00Z", deadline("\"2026-12-31\""))
        assertEquals("2026-12-31T07:30:00Z", deadline("\"2026-12-31T09:30\""))
        assertEquals("2026-12-31T07:30:00Z", deadline("\"2026-12-31 09:30\""))
        assertEquals("2026-12-31T09:30:00Z", deadline("\"2026-12-31T09:30:00Z\""))
        assertEquals("2026-12-31T14:30:00Z", deadline("\"2026-12-31T09:30-05:00\""))
        assertEquals("2026-12-31T14:30:00Z", deadline("\"2026-12-31T09:30-05:00[America/New_York]\""))
        assertEquals("none", deadline("null")); assertEquals("none", deadline("\"\""))
    }

    @Test fun aDeadlineThatCannotBeReadWholeIsRefusedNotCut() {
        listOf("\"2026-12-31 in the evening\"", "\"2026-12-31T25:00\"", "\"2026-12-31T09:30 Beirut\"",
            "\"2026-02-30\"", "20261231", "true")
            .forEach { assertNull(it, deadline(it)) }
    }

    /** GPT G27-01: "2", 2.9 and true were read as a number, and the order of the tasks was guessed. */
    @Test fun aLinkThatIsNotAWholeNumberIsRefused() {
        listOf("[\"1\"]", "[1.9]", "[true]", "[null]", "1", "\"1\"", "{\"task\":1}", "[0]", "[-1]", "[9999999999]")
            .forEach {
            val r = GoalPlanner.check(plan(task("a"), task("b", it)), offered)
            assertTrue(it, r is GoalPlanner.Result.Rejected && r.reasons.single().contains("whole numbers"))
        }
        val none = GoalPlanner.check(plan(task("a"), task("b", "null")), offered) as GoalPlanner.Result.Ok
        assertEquals(emptyList<Int>(), none.items[1].after)
    }
}
