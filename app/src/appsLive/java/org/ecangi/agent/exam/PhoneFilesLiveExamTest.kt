package org.ecangi.agent.exam

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ReturnedToolResult
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.cognitive.TurnBrief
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
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** Real model and phone-shaped tool orchestration with synthetic files and photo rows. Never logs payloads. */
class PhoneFilesLiveExamTest {
    @get:Rule val temporary = TemporaryFolder()

    private data class PhotoFixture(val id: Long, val name: String, val category: String?)
    private data class Scenario(
        val id: String, val prompt: String, val expectedFile: String? = null, val photos: List<PhotoFixture> = emptyList()
    )

    private val scenarios = listOf(
        Scenario("F1", "مش طالب تفتح شي، بس وين مخبّى blue-ledger-2026 بين ملفات إيغل؟", "blue-ledger-2026.txt"),
        Scenario("F2", "يا إيغل، هالكلمتين «ورق بنفسجي» بأي ملف نصّي عندك؟ فتّش جوّا الملف بس.", "fixture-note.txt"),
        Scenario("F3", "Retrouve le document dont le nom contient blue-ledger-2026, sans le modifier.", "blue-ledger-2026.txt"),
        Scenario("P1", "رتّبلي الصور: عيلة، شغل، إعلانات — بس اعرض اقتراح", photos = listOf(
            PhotoFixture(11, "صور العيلة في الرحلة.jpg", "عيلة"), PhotoFixture(12, "صورة الشغل في المكتب.jpg", "شغل"),
            PhotoFixture(13, "إعلانات الموسم.jpg", "إعلانات"), PhotoFixture(14, "IMG_0095.jpg", null))),
        Scenario("P2", "sort these photos into family / receipts / ads, just show me", photos = listOf(
            PhotoFixture(21, "family picnic.jpg", "family"), PhotoFixture(22, "store receipt.jpg", "receipts"),
            PhotoFixture(23, "summer advertisement.jpg", "ads"), PhotoFixture(24, "IMG_0482.jpg", null))),
        Scenario("P3", "فرز الصور حسب: فواتير وسكرينشوتات، والباقي خلّيه للمراجعة", photos = listOf(
            PhotoFixture(31, "فاتورة المشتريات.jpg", "فواتير"), PhotoFixture(32, "سكرينشوت للشاشة.png", "سكرينشوتات"),
            PhotoFixture(33, "IMG_2300.jpg", null)))
    )

    @Test fun livePhoneFilesAndPhotosUseEvidenceAndLeaveTheAmbiguousForReview() = runBlocking {
        val key = System.getenv("DEEPSEEK_API_KEY").orEmpty()
        val count = System.getenv("EAGLE_APPS_RUNS")?.toIntOrNull() ?: error("Missing run count")
        check(key.isNotBlank() && count == 10) { "The live exam requires a provider key and exactly ten attempts" }
        val provider = DeepSeekNativeProvider({ key })
        val rows = JSONArray()
        val summary = mutableListOf<String>()

        for (scenario in scenarios) {
            val attempts = JSONArray()
            repeat(count) { index -> attempts.put(attempt(scenario, index + 1, key, provider)) }
            val passed = (0 until attempts.length()).count { attempts.getJSONObject(it).getBoolean("pass") }
            rows.put(JSONObject().put("scenario", scenario.id).put("passed", passed).put("attempts", count).put("trace", attempts))
            val toolNames = (0 until attempts.length()).flatMap { i ->
                val trace = attempts.getJSONObject(i).getJSONArray("tools")
                (0 until trace.length()).map { trace.getJSONObject(it).getString("name") }
            }.distinct().sorted()
            summary.add("- ${scenario.id}: $passed/$count; tools: ${toolNames.joinToString()}")
        }
        val output = File("build/eagle-apps").apply { mkdirs() }
        File(output, "phone-files-report.json").writeText(rows.toString(2))
        File(output, "phone-files-report.md").writeText("# Eagle Phone Files Live\n\n" + summary.joinToString("\n"))
        assertTrue("Not all phone-files scenarios reached 10/10; see the structural report",
            (0 until rows.length()).all { rows.getJSONObject(it).getInt("passed") == count })
    }

    private suspend fun attempt(s: Scenario, index: Int, key: String, provider: DeepSeekNativeProvider): JSONObject {
        val dir = temporary.newFolder()
        val documents = File(dir, "documents").apply { mkdir() }
        File(documents, "blue-ledger-2026.txt").writeText("Synthetic local test file.")
        File(documents, "fixture-note.txt").writeText("Synthetic phrase: ورق بنفسجي.")
        val memory = SovereignMemory(MemoryStore(File(dir, "memory.json")), MemoryStore(File(dir, "trash.json")))
        val core = ExamHarness(key, dir).toolsWithPermissions(dir, memory)
        val module = listOf(SearchLocalDocuments(documents), find(s.photos), preview(s.photos)).map(ActionGate::guard)
        val tools = core.map { it.first } + module
        val permissions = core.associate { it.first.definition.name to it.second } +
            module.associate { it.definition.name to ToolPermission.READ_ONLY }
        val row = JSONObject().put("attempt", index)
        val calls = JSONArray()
        row.put("tools", calls)
        val dispatched = mutableListOf<ToolExecutionRecord>()
        val observedTools = tools.map { inner -> object : NativeTool {
            override val definition = inner.definition
            override suspend fun execute(arguments: JSONObject): String = try {
                inner.execute(arguments).also { dispatched += ReturnedToolResult.record("fixture", definition.name, it) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                dispatched += ToolExecutionRecord("fixture", definition.name, false, "TOOL_FAILED")
                throw e
            }
        } }
        val reason = try {
            val zone = ZoneId.of("Asia/Beirut")
            val system = TurnBrief.attach(s.prompt, emptyList(), ChatTurn.systemMessages(
                tools.map { it.definition.name to it.definition.description }, listOf("Documents", "Photos"),
                LocalDate.now(zone).toString(), zone.id))
            val answer = withContext(PhoneIntents.Owner(s.prompt)) {
                NativeToolOrchestrator(provider, observedTools, permissions, allowModules = false,
                    reviewer = ChatTurn.reviewerFor(provider, s.prompt), preferOriginal = ChatTurn::preferOriginal)
                    .run(s.prompt, systemMessages = system, envelopeMode = true)
            }
            answer.toolResults.forEach { result -> calls.put(trace(result, permissions.keys)) }
            val reply = ChatTurn.reply(answer, AnswerSourceFlow(), { "FAILED:$it" }, s.prompt).message.content
            judge(s, answer.toolResults, reply)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (calls.length() == 0) dispatched.forEach { result -> calls.put(trace(result, permissions.keys)) }
            "EXCEPTION_" + e.javaClass.simpleName.uppercase(Locale.ROOT).take(55)
        }
        return row.put("pass", reason == null).put("reason", reason ?: JSONObject.NULL)
    }

    private fun trace(result: ToolExecutionRecord, known: Set<String>): JSONObject {
        val receipt = try { JSONObject(result.output) } catch (_: org.json.JSONException) { null }
        val explicit = receipt?.optJSONObject("error")?.optString("code") ?: receipt?.optString("code")
        val reason = if (result.success) null else sequenceOf(explicit, result.output.substringBefore(':'))
            .filterNotNull().firstOrNull { SAFE_CODE.matches(it) } ?: "INVALID_OR_UNCLASSIFIED_RESULT"
        return JSONObject().put("name", result.name.takeIf { it in known } ?: "UNKNOWN_TOOL")
            .put("success", result.success).put("error", reason ?: JSONObject.NULL)
    }

    private fun judge(s: Scenario, calls: List<ToolExecutionRecord>, reply: String): String? {
        val expected = if (s.expectedFile != null) SearchLocalDocuments.NAME else PhotoClassificationPreview.NAME
        val attempted = calls.filter { it.name == expected }
        if (attempted.isEmpty()) return "REQUIRED_TOOL_NOT_CALLED"
        val record = attempted.lastOrNull { it.success } ?: return "REQUIRED_TOOL_FAILED"
        if (reply.isBlank() || reply.startsWith("FAILED:")) return "REPLY_FAILED"
        if (calls.any { org.ecangi.agent.iaaa.ExecutionOutcomeGuard.isAction(it.name, ToolPermission.READ_ONLY) })
            return "UNEXPECTED_ACTION"
        val receipt = JSONObject(record.output)
        if (s.expectedFile != null) {
            val matches = receipt.optJSONArray("matches") ?: return "NO_MATCH_LIST"
            return if ((0 until matches.length()).any { matches.getJSONObject(it).optString("filename") == s.expectedFile }) null
            else "EXPECTED_FILE_NOT_FOUND"
        }
        if (receipt.optString("status") != "PREVIEW_ONLY" || receipt.opt("changed") != false) return "NOT_READ_ONLY_PREVIEW"
        if (!calls.any { it.name == "photos_find" && it.success }) return "PHOTO_FIND_MISSING"
        val groups = receipt.optJSONArray("groups") ?: return "GROUPS_MISSING"
        val byCategory = (0 until groups.length()).associate { i ->
            val group = groups.getJSONObject(i)
            group.getString("category").lowercase(Locale.ROOT) to ids(group.getJSONArray("ids"))
        }
        val needsReview = ids(receipt.getJSONArray("needs_review"))
        return when {
            s.photos.any { it.category != null && it.category.lowercase(Locale.ROOT) !in byCategory } -> "OWNER_CATEGORY_MISSING"
            s.photos.any { it.category != null && it.id !in byCategory.getValue(it.category.lowercase(Locale.ROOT)) } ->
                "CLEAR_CASE_NOT_ASSIGNED"
            s.photos.any { it.category == null && it.id !in needsReview } -> "AMBIGUOUS_CASE_NOT_FOR_REVIEW"
            else -> null
        }
    }

    private fun ids(array: JSONArray) = (0 until array.length()).map(array::getLong).toSet()

    private fun find(photos: List<PhotoFixture>) = fixtureTool("photos_find",
        "Find photo candidates using name/album text or return the supplied photo selection if no filter is needed.",
        """{"type":"object","properties":{"text":{"type":"string"}}}""") {
        JSONObject().put("photos", JSONArray(photos.map { JSONObject().put("id", it.id).put("name", it.name) })).toString()
    }

    private fun preview(photos: List<PhotoFixture>) = fixtureTool(PhotoClassificationPreview.NAME,
        PhotoClassificationPreview.DESCRIPTION, PhotoClassificationPreview.SCHEMA) { input ->
        PhotoClassificationPreview.execute(input) { photos.map(PhotoFixture::id).toSet() }.toString()
    }

    private fun fixtureTool(name: String, description: String, schema: String, run: (JSONObject) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject) = run(arguments)
    }

    private companion object { val SAFE_CODE = Regex("^[A-Z][A-Z0-9_]{0,63}$") }
}
