package org.ecangi.agent.iaaa.mcp

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** One honest line per server for the weekly report: only facts Eagle measured; unknown is written as unknown. */
internal object McpWeeklyLine {
    fun lines(servers: List<McpServer>, hub: McpHub): List<String> = servers.map { line(it, hub) }

    private fun line(s: McpServer, hub: McpHub): String {
        val colors = s.tools.groupingBy { hub.assess(s, it).color }.eachCount()
        val tested = s.tools.count { it.fixture == FixtureResult.PASS }
        val failed = s.tools.count { it.fixture == FixtureResult.FAIL }
        val checked = if (s.checkedAt <= 0) "never checked" else stamp(s.checkedAt)
        val status = s.lastError?.let { "last check failed: $it" } ?: "reachable at last check"
        return "${s.name} | green ${colors[McpColor.GREEN] ?: 0}, yellow ${colors[McpColor.YELLOW] ?: 0}, " +
            "red ${colors[McpColor.RED] ?: 0} | tests passed $tested, failed $failed | cost ${s.cost.name.lowercase()} | " +
            "checked $checked | $status"
    }

    private fun stamp(time: Long): String = SimpleDateFormat("EEE d MMM, h:mm a", Locale.ENGLISH)
        .apply { timeZone = TimeZone.getTimeZone("Asia/Beirut") }.format(Date(time))
}
