package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.diag.DatabaseCheck
import org.ecangi.agent.iaaa.diag.ExitHistory
import org.ecangi.agent.iaaa.diag.Findings
import org.ecangi.agent.iaaa.diag.HealthDetails
import org.ecangi.agent.iaaa.diag.HealthReport
import org.ecangi.agent.iaaa.diag.Incident
import org.ecangi.agent.iaaa.diag.Resources
import org.ecangi.agent.iaaa.diag.ToolFailureHistory
import org.ecangi.agent.iaaa.perf.PaceDay
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/** QA-08, QA-09: what the health report says in English, his screen says in his language. */
class ReportWordsTest {
    private val arabic = Regex("[\\u0621-\\u064A]")

    private fun <T> speaking(language: String, block: () -> T): T {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(language))
        try { return block() } finally { Locale.setDefault(before) }
    }

    private fun everySaid(all: Collection<String>) {
        assertEquals(emptyList<String>(), speaking("ar") {
            all.filterNot { arabic.containsMatchIn(ReportWords.of(it)) } })
        assertEquals(emptyList<String>(), speaking("fr") { all.filter { ReportWords.of(it) == it } })
    }

    /** Read from the source, so that a new check cannot bring an English title to his screen unseen. */
    @Test fun `every problem Eagle can find has a title in his language`() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val agent = File(root, "org/ecangi/agent/iaaa")
        val title = Regex("(?:Severity\\.P\\d|sev|title =),?\\s*\"([A-Z\\$][^\"]{8,})\"(?! \\+)")
        val titles = listOf("diag", "perf", "governance/UpdateCheck.kt").flatMap { File(agent, it).walkTopDown() }
            .filter { it.extension == "kt" }.flatMap { file -> title.findAll(file.readText()).map {
                it.groupValues[1] } }
            .map { it.replace(Regex("\\$\\{[^}]*\\}|\\$\\w+"), "X") }
        assertTrue("$titles", titles.size > 25)
        val databases = listOf(DatabaseCheck.State.DAMAGED, DatabaseCheck.State.UNAVAILABLE)
            .map { DatabaseCheck.Result("facts", it) }.let(DatabaseCheck::incidents).map { it.title }
        val ends = (2..12).map(ExitHistory::meaning).filter { it.fault }.map { it.label }
        everySaid(titles + databases + ends + ends.map { "The app's process ended: $it" })
    }

    @Test fun `every measured line and every limit of the check is said in his language`() {
        val full = PaceDay(cold = listOf(900), frames = 100, slow = 3, touches = 40, late = 2, freezes = 1)
        val values = Resources.usage { null } + Resources.usage { error("unreadable") } +
            listOf("network since boot (this app)" to "bytes", "memory (PSS)" to "KB",
                "CPU time of this process" to "ms",
                "battery level" to "%", "app storage" to "bytes").map {
                    (name, unit) -> Resources.Value(name, 5_000_000, unit, Resources.Basis.MEASURED) } +
            Resources.Value("battery used by Eagle", null, "", Resources.Basis.UNAVAILABLE)
        val databases = DatabaseCheck.State.entries.map { DatabaseCheck.line(DatabaseCheck.Result("memory and chats",
            it)) }
        everySaid(Findings.lines(full) + Findings.lines(PaceDay()) + values.map(Resources::line) + databases +
            HealthReport.coverage(true) + HealthReport.coverage(false) +
                "Not measured yet (after the first daily check).")
        assertEquals("memory (PSS): 4.9 MB", speaking("en") { ReportWords.of("memory (PSS): 5000 KB (MEASURED)") })
    }

    @Test fun `every tool and every reason it failed is said in his language`() {
        everySaid(ToolFailureHistory.Action.entries.map { it.title } +
            ToolFailureHistory.Code.entries.map { it.reason })
        val group = ToolFailureHistory.Group(ToolFailureHistory.Action.WEB_PAGE,
            ToolFailureHistory.Code.PERMISSION_DENIED, "v@1#2", 1, 2, 3)
        val line = speaking("en") { HealthWords.failure(group, "Blocked by Eagle") }
        assertTrue(line, line.startsWith("Read a web page · Blocked by Eagle · PERMISSION_DENIED · Eagle refused") &&
            "3×" in line)
    }

    @Test fun `the money line keeps its amounts in every language`() {
        val details = HealthDetails(null, null)
        val spend = listOf(SpendMeter.Status(1_000_000, 2_000_000, false, 5_000_000),
            SpendMeter.Status(1_000_000, 7_000_000, true, 5_000_000, true), SpendMeter.Status(0, 0, false, null))
            .map { details.spendLine(HealthDetails.Provider.DEEPSEEK, it) }
        everySaid(spend)
        listOf("ar", "fr").forEach { language -> speaking(language) {
            spend.forEach { line -> Regex("\\d+\\.\\d+").findAll(line).forEach {
                assertTrue(line, it.value in ReportWords.of(line)) } } } }
        assertEquals(spend, speaking("en") { spend.map(ReportWords::of) })
    }

    @Test fun `a problem is shown with words for its severity and cause and its evidence stays`() = speaking("ar") {
        val problem = Incident("f", "performance", "slow-start", Incident.Severity.P2, "Eagle opens slowly", observed =
            "9000 ms",
            cause = Incident.Cause.CONFIRMED, count = 4)
        assertEquals("Eagle بطيء عند الفتح · خطورة متوسطة", HealthWords.title(problem))
        assertTrue(HealthWords.state(problem), HealthWords.state(problem).endsWith("السبب: مؤكد · تكررت 4×"))
        assertTrue("9000 ms" in HealthWords.technical(problem))
        assertEquals(5, Incident.Severity.entries.map { HealthWords.title(problem.copy(severity = it)) }.toSet().size)
        assertEquals("Something new", ReportWords.of("Something new"))
    }
}
