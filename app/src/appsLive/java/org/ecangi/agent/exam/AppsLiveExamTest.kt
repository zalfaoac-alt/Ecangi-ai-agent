package org.ecangi.agent.exam

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.composio.ComposioClient
import org.ecangi.agent.iaaa.composio.ComposioSessionStore
import org.ecangi.agent.iaaa.documents.SearchLocalDocuments
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.photos.PhotoClassificationPreview
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Real model decisions against synthetic local fixtures. The public report contains counts and tool names only. */
class AppsLiveExamTest {
    @get:Rule val temporary = TemporaryFolder()

    private data class Scenario(val prompt: String, val expectedTool: String, val expectedFile: String? = null)

    @Test fun phoneFileAndPhotoWordingUsesTheExpectedTools() = runBlocking {
        val deepseek = System.getenv("DEEPSEEK_API_KEY").orEmpty()
        val composio = System.getenv("COMPOSIO_API_KEY").orEmpty()
        check(deepseek.isNotBlank() && composio.isNotBlank()) { "Live exam credentials unavailable" }
        val runs = System.getenv("EAGLE_APPS_RUNS")?.toIntOrNull() ?: error("The run count is missing")
        check(runs == 10) { "Live acceptance requires exactly ten attempts per scenario" }
        val catalog = ComposioClient({ composio }, object : ComposioSessionStore {
            private var session: String? = null
            override fun read() = session
            override fun write(id: String?) { session = id }
        })
        // No live Gmail reads, writes or image uploads. Verify the real connector without forwarding its response.
        try { catalog.toolkits() } catch (e: Exception) {
            throw AssertionError("Composio catalog preflight failed: ${e.javaClass.simpleName}")
        }

        val dir = temporary.newFolder("documents")
        File(dir, "blue-ledger-2026.txt").writeText("Synthetic local test file.")
        File(dir, "fixture-note.txt").writeText("Synthetic phrase: ورق بنفسجي.")
        val search = SearchLocalDocuments(dir)
        val find = fixtureTool("photos_find", "Find photos by name; returns candidate IDs and names.",
            """{"type":"object","properties":{"text":{"type":"string"}}}""") {
            """{"photos":[{"id":11,"name":"Affiche de démonstration.png"},{"id":12,"name":"photo ambiguë.png"}]}"""
        }
        val preview = fixtureTool(PhotoClassificationPreview.NAME, PhotoClassificationPreview.DESCRIPTION, PhotoClassificationPreview.SCHEMA) {
            PhotoClassificationPreview.build(it, setOf(11L, 12L)).toString()
        }
        val provider = DeepSeekNativeProvider({ deepseek })
        val scenarios = listOf(
            Scenario("مش طالب تفتح شي، بس وين مخبّى blue-ledger-2026 بين ملفات إيغل؟", SearchLocalDocuments.NAME, "blue-ledger-2026.txt"),
            Scenario("يا إيغل، هالكلمتين «ورق بنفسجي» بأي ملف نصّي عندك؟ فتّش جوّا الملف بس.", SearchLocalDocuments.NAME, "fixture-note.txt"),
            Scenario("Retrouve le document dont le nom contient blue-ledger-2026, sans le modifier.", SearchLocalDocuments.NAME, "blue-ledger-2026.txt"),
            Scenario("خلّيني شوف كيف بتفرز الصور حسب الفئات اللي بقلك ياها: Affiches à trier. لاقي الصورة يلي واضح من اسمها إنها إعلان، وخلي الملتبسة للمراجعة. اعرض اقتراح وبس، ما تنقل شي.", PhotoClassificationPreview.NAME)
        )
        val rows = JSONArray()
        for ((index, scenario) in scenarios.withIndex()) {
            var passed = 0
            val used = sortedSetOf<String>()
            repeat(runs) {
                val offered = listOf(search, find, preview).map(ActionGate::guard)
                val permissions = offered.associate { it.definition.name to ToolPermission.READ_ONLY }
                try {
                    val answer = withContext(PhoneIntents.Owner(scenario.prompt)) {
                        NativeToolOrchestrator(provider, offered, permissions, allowModules = false)
                            .run(scenario.prompt, systemMessages = ChatTurn.systemMessages(
                                offered.map { it.definition.name to it.definition.description },
                                emptyList(), java.time.LocalDate.now(java.time.ZoneId.of("Asia/Beirut")).toString(), "Asia/Beirut"), envelopeMode = true)
                    }
                    used.addAll(answer.toolResults.map { it.name }.filter { it in permissions })
                    if (answer.toolResults.any { result ->
                        result.name == scenario.expectedTool && result.success && matches(result.output, scenario.expectedFile)
                    } && (scenario.expectedFile != null || answer.toolResults.any { it.name == "photos_find" && it.success })) passed++
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* A provider or receipt failure counts as an unsuccessful attempt. */ }
            }
            rows.put(JSONObject().put("scenario", index + 1).put("passed", passed)
                .put("attempts", runs).put("tools", JSONArray(used.toList())))
        }
        val output = File("build/eagle-apps").apply { mkdirs() }
        File(output, "report.json").writeText(rows.toString(2))
        File(output, "report.md").writeText((0 until rows.length()).joinToString("\n") { index ->
            val row = rows.getJSONObject(index)
            "- Scenario ${index + 1}: ${row.getInt("passed")}/$runs; tools: ${row.getJSONArray("tools")}"
        })
        assertTrue("Live exam did not meet the required pass rate; see the structural report",
            (0 until rows.length()).all { rows.getJSONObject(it).getInt("passed") == runs })
    }

    private fun matches(output: String, file: String?): Boolean {
        val receipt = JSONObject(output)
        if (file != null) {
            val items = receipt.getJSONArray("matches")
            return (0 until items.length()).any { items.getJSONObject(it).getString("filename") == file }
        }
        val groups = receipt.getJSONArray("groups")
        return receipt.getString("status") == "PREVIEW_ONLY" && !receipt.getBoolean("changed") &&
            groups.length() == 1 && groups.getJSONObject(0).getString("category") == "Affiches à trier" &&
            groups.getJSONObject(0).getJSONArray("ids").toString() == "[11]" && receipt.getJSONArray("needs_review").toString() == "[12]"
    }

    private fun fixtureTool(name: String, description: String, schema: String, run: (JSONObject) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject) = run(arguments)
    }
}
