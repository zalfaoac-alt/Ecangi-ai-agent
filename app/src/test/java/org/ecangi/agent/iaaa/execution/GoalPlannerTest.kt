package org.ecangi.agent.iaaa.execution

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

class GoalPlannerTest {
    private val offered = setOf("web_search", "read_web_page", "save_to_file")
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
}
