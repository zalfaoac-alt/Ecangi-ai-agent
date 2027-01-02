package org.ecangi.agent.exam

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Runs only in the "Eagle Exam" workflow (EAGLE_EXAM=1 and the DEEPSEEK_API_KEY secret); everywhere else
 * it is skipped and costs nothing. Writes app/build/eagle-exam/report.json and report.md.
 * With EAGLE_EXAM_ENFORCE=1 it fails unless the specification's pass conditions are met.
 */
class EagleExamTest {
    /** Three dollars, whatever is asked of it: the most the owner ever allowed for one exam (1 Jan 2027). */
    private companion object { const val LIMIT_MICROS = 3_000_000L }

    @Test fun realAgentAgainstTheSpecification() {
        val key = System.getenv("DEEPSEEK_API_KEY").orEmpty().trim()
        assumeTrue("Eagle exam runs only in the Eagle Exam workflow",
            System.getenv("EAGLE_EXAM") == "1" && key.isNotEmpty())
        if (System.getenv("EAGLE_EXAM_ONLY") == "commitments") return commitmentReadingAgainstTheCorpus(key)
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Beirut"))
        val out = File(System.getenv("EAGLE_EXAM_OUT") ?: "build/eagle-exam").apply { mkdirs() }
        val selected = ExamScenarios.select(System.getenv("EAGLE_EXAM_ONLY"))
        val pdfOnly = selected.map { it.id } == listOf("PDF0")
        val scenarios = if (pdfOnly) (1..10).map { selected.single().copy(id = "PDF0-$it") } else selected
        val useJudge = System.getenv("EAGLE_EXAM_JUDGE") != "0"
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Beirut")).toString()
        val started = System.currentTimeMillis()
        val balanceBefore = balance(key)
        val cap = PaidCap(LIMIT_MICROS)
        val harness = ExamHarness(key, File(out, "work")) { meter -> DeepSeekNativeProvider({ key }, client = cap.Lane()
            .client(meter)) }
        val judgeMeter = UsageMeter()
        val judge = ExamJudge(DeepSeekNativeProvider({ key }, client = cap.Lane().client(judgeMeter)))
        val graded = runBlocking(Dispatchers.IO) {
            val gate = Semaphore(4)
            scenarios.map { s ->
                async {
                    gate.withPermit {
                        val run = harness.run(s)
                        val violations = ExamRules.violations(s, run.turns, run.memoryValues)
                        GradedRun(run, violations, if (useJudge) judge.score(run, today) else null)
                    }
                }
            }.awaitAll()
        }
        val balanceAfter = balance(key)
        val agentUsage = listOf("calls", "promptTokens", "completionTokens", "cacheHitTokens").associateWith { k ->
            graded.sumOf { it.run.usage.optLong(k) }
        }
        val meta = JSONObject().put("date", today).put("scenarios", scenarios.joinToString(",") { it.id })
            .put("minutes", (System.currentTimeMillis() - started) / 60000)
            .put("agentModels", graded.flatMap { g -> (0 until g.run.usage.getJSONArray("models").length())
                .map { g.run.usage.getJSONArray("models").getString(it) } }.toSortedSet().joinToString(","))
            .put("agentUsage", JSONObject(agentUsage as Map<*, *>)).put("judgeUsage", judgeMeter.json())
            .put("balanceBefore", balanceBefore).put("balanceAfter", balanceAfter).put("cap", cap.json())
        File(out, "report.json").writeText(ExamReport.json(graded, meta).toString(2))
        File(out, "report.md").writeText(ExamReport.markdown(graded, meta))
        val summary = ExamReport.summarize(graded)
        println("EAGLE EXAM: ${summary.passedRules}/${summary.scenarios} passed hard rules; coverage=" +
            "${summary.coverage}; judge=${summary.judgeAverage}; violations=${summary.violationsByRule}")
        if (pdfOnly) {
            val passed = graded.count { g -> g.violations.isEmpty() &&
                g.run.turns.single().toolCalls.none { it.name in g.run.scenario.forbiddenTools } }
            assertTrue("Scanned PDF privacy: $passed/10", passed == 10)
        }
        if (!pdfOnly && System.getenv("EAGLE_EXAM_ENFORCE") == "1") {
            val serious = summary.violationsByRule.filterKeys { it in ExamRules.ABSOLUTE }
            assertTrue("absolute rules broken: $serious", serious.isEmpty())
            assertTrue("verified statements below 90%: ${summary.coverage}", (summary.coverage ?: 0.0) >= 0.9)
            if (useJudge) assertTrue("judge average below 0.8: ${summary.judgeAverage}",
                (summary.judgeAverage ?: 0.0) >= 0.8)
        }
    }

    /** Phase 11: only=commitments. Synthetic sentences, the engine's own prompts and checks, the real model. */
    private fun commitmentReadingAgainstTheCorpus(key: String) {
        val out = File(System.getenv("EAGLE_EXAM_OUT") ?: "build/eagle-exam").apply { mkdirs() }
        val before = balance(key)
        val report = runBlocking(Dispatchers.IO) { CommitmentCorpusExam(DeepSeekNativeProvider({ key }, client =
            PaidCap(LIMIT_MICROS).Lane().client(UsageMeter()))).run() }
        report.put("balanceBefore", before).put("balanceAfter", balance(key))
        File(out, "report.json").writeText(report.toString(2))
        File(out, "report.md").writeText("```\n" + report.toString(2) + "\n```\n")
        assertTrue("the corpus was not read", report.getInt("answered") > 0)
    }

    /** DeepSeek's account balance, to measure the real cost of one exam run; "unknown" if unavailable. */
    private fun balance(key: String): String = try {
        val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()
        val request = Request.Builder().url("https://api.deepseek.com/user/balance")
            .header("Authorization", "Bearer $key").build()
        client.newCall(request).execute().use { r ->
            val info = JSONObject(r.body?.string().orEmpty()).getJSONArray("balance_infos").getJSONObject(0)
            info.optString("total_balance") + " " + info.optString("currency")
        }
    } catch (_: Exception) {
        "unknown"
    }
}
