package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.access
import org.ecangi.agent.iaaa.orchestra.OrchestraFixtures.option
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolPickerTest {
    private val seen = OrchestraFixtures.experience()
    private val picker = ToolPicker(seen)
    private fun keys(need: String, vararg pool: ToolOption, read: Boolean = false) =
        picker.order(need, pool.toList(), read).map { it.option.key }

    private fun weather(key: String, cost: ToolCost = ToolCost.UNKNOWN, readiness: Readiness = Readiness.READY,
        origin: String = key) = option(key, "weather_forecast", "Weather forecast", access(origin, cost, readiness))

    @Test fun freeWinsBetweenToolsThatFitEqually() {
        assertEquals("mcp:free", keys("weather forecast", weather("mcp:any"), weather("mcp:free", ToolCost.FREE),
            weather("mcp:paid", ToolCost.PAID)).first())
    }

    @Test fun aFreeToolThatDoesNotDoTheJobNeverWins() {
        val weak = option("phone:notes", "weather_notes", "Write notes", access("notes", ToolCost.FREE))
        assertEquals("composio:W", keys("weather forecast", weak, weather("composio:W")).first())
        assertTrue(keys("translate a letter", weather("a", ToolCost.FREE)).isEmpty())
    }

    @Test fun usableNowBeatsConnectionNeededEvenWhenThatOneIsFree() {
        val later = weather("mcp:later", ToolCost.FREE, Readiness.NEEDS_CONNECTION)
        assertEquals("mcp:now", keys("weather forecast", later, weather("mcp:now")).first())
    }

    @Test fun provenQualityThenSpeedBreakTheRemainingTies() {
        repeat(8) { seen.record("mcp:good", true, 900); seen.record("mcp:bad", it % 2 == 0, 100) }
        assertEquals("mcp:good", keys("weather forecast", weather("mcp:bad"), weather("mcp:good")).first())
        repeat(8) { seen.record("mcp:fast", true, 100) }
        assertEquals("mcp:fast", keys("weather forecast", weather("mcp:good"), weather("mcp:fast")).first())
    }

    @Test fun aToolThatKeepsFailingGoesLastButIsNotHidden() {
        repeat(3) { seen.record("mcp:free", false, null) }
        val pool = listOf(weather("mcp:free", ToolCost.FREE), weather("mcp:b"))
        val order = picker.order("weather forecast", pool, false)
        assertEquals(listOf("mcp:b", "mcp:free"), order.map { it.option.key })
        assertTrue(order.last().resting)
    }

    @Test fun aStepThatFeedsAnotherPrefersAResultEagleCanRead() {
        val app = weather("composio:W", ToolCost.FREE); val open = weather("mcp:s/w", ToolCost.PAID)
        assertEquals("mcp:s/w", keys("weather forecast", app, open, read = true).first())
        assertEquals("composio:W", keys("weather forecast", app, open).first())
    }

    @Test fun theFirstReplacementComesFromAnotherOrigin() {
        val order = keys("weather forecast", weather("mcp:s1/a", ToolCost.FREE, origin = "s1"),
            weather("mcp:s1/b", ToolCost.FREE, origin = "s1"), weather("mcp:s2/c", ToolCost.PAID, origin = "s2"))
        assertEquals(listOf("mcp:s1/a", "mcp:s2/c", "mcp:s1/b"), order)
    }

    @Test fun theOrderDoesNotDependOnTheOrderFound() {
        val all = listOf(weather("mcp:c"), weather("mcp:a"), weather("mcp:b"), weather("mcp:d"))
        val first = picker.order("weather forecast", all, false).map { it.option.key }
        assertEquals(ToolPicker.SHOWN, first.size)
        assertEquals(first, picker.order("weather forecast", all.reversed(), false).map { it.option.key })
    }
}
