package org.ecangi.agent.exam

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.TimeZone

/**
 * The free measure: Eagle's own way of working with an open model on the same machine instead of the paid service.
 * It costs nothing and uses no key. Its level is the open model's, so only two runs of this test may be compared with
 * each other (before and after a change), never with a run on DeepSeek. Writes one report per repeat as it goes.
 */
class FreeExamTest {
    @Test fun eagleWithAnOpenModel() {
        val url = System.getenv("EAGLE_FREE_EXAM_URL").orEmpty()
        assumeTrue("the free exam runs only beside a model on this machine", url.isNotEmpty())
        val base = url.toHttpUrl()
        require(base.host in setOf("127.0.0.1", "localhost")) { "the free exam never calls a service" }
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Beirut"))
        val out = File(System.getenv("EAGLE_EXAM_OUT") ?: "build/eagle-exam").apply { mkdirs() }
        val (shard, shards) = (System.getenv("EAGLE_EXAM_SHARD") ?: "1/1").split('/').map { it.trim().toInt() }
        val scenarios = ExamScenarios.select(System.getenv("EAGLE_EXAM_ONLY")).filterIndexed {
            i, _ -> i % shards == shard - 1 }
        val harness = ExamHarness("local", File(out, "work"), TURN_MS) { meter ->
            DeepSeekNativeProvider({ "local" }, client = meter.localClient(base)) }
        val rows = JSONArray()
        repeat((System.getenv("EAGLE_EXAM_REPEATS") ?: "1").toInt()) { round ->
            scenarios.forEach { s ->
                val run = runBlocking(Dispatchers.IO) { harness.run(s) }
                val row = row(run).put("round", round + 1)
                rows.put(row)
                println("FREE EXAM ${s.id} round ${round + 1}: " + row.getJSONArray("violations"))
                run.turns.forEach { t -> println("FREE EXAM SAID ${s.id} ${round + 1} ${t.seconds}s ${t.mode}: " +
                    t.annotated.replace('\n', ' ').take(420)) }
                File(out, "free-$shard.json").writeText(JSONObject().put("shard", shard)
                    .put("model", System.getenv("EAGLE_FREE_EXAM_MODEL").orEmpty()).put("rows", rows).toString(1))
            }
        }
        assertTrue("nothing was measured", rows.length() > 0)
    }

    companion object {
        private const val TURN_MS = 100 * 60_000L

        /** One scenario's result; the exam's report tool (free_exam_report.py) adds the shards together. */
        fun row(run: ScenarioRun): JSONObject {
            val case = OwnerScenarios.of(run.scenario.id)
            val general = ExamRules.violations(run.scenario, run.turns, run.memoryValues)
            val violations = if (case == null) general else
                OwnerScenarios.general(case, general) + OwnerScenarios.violations(case, run.turns)
            return JSONObject().put("id", run.scenario.id).put("group", run.scenario.group)
                .put("kind", run.scenario.id.takeWhile { it.isLetter() })
                .put("holdout", case?.holdout == true).put("violations", JSONArray(violations)).put("usage", run.usage)
                .put("turns", JSONArray().apply {
                    run.turns.forEachIndexed { k, t ->
                        put(JSONObject().put("prompt", t.prompt.take(ANSWER)).put("answer", t.annotated.take(ANSWER))
                            .put("mode", t.mode).put("seconds", t.seconds).put("error", t.error ?: JSONObject.NULL)
                            .put("factual", t.factual).put("verified", t.verified)
                            .put("asked", JSONArray(t.approvalsRequested))
                            .put("tools", run.details.getOrNull(k)?.optJSONArray("executed") ?: JSONArray()))
                    }
                })
        }

        private const val ANSWER = 6000
    }
}
