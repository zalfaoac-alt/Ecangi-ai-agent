package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.json.JSONObject
import org.junit.Test

/** Runs the 72 blind EAGLE-Fahm inputs through the production router and prints one line per case. Scoring happens later, outside the repo. */
class FahmBlindRunTest {
    @Test fun runBlindInputs() {
        val stream = javaClass.classLoader!!.getResourceAsStream("fahm/inputs.jsonl")!!
        val rows = stream.bufferedReader(Charsets.UTF_8).readLines().filter { it.isNotBlank() }
        var errors = 0
        rows.forEach { line ->
            val row = JSONObject(line)
            val id = row.getString("id")
            val turns = row.getJSONArray("context_turns")
            val memory = row.getJSONObject("confirmed_memory")
            // A null memory value means nothing is confirmed for that slot, so it adds no fact.
            val facts = memory.keys().asSequence().mapNotNull { key ->
                (memory.opt(key) as? String)?.let { FactStore.Fact("mem-$key", it, FactStore.Kind.PROFILE, 1, 1, slot = key) }
            }.toList()
            val plan = try {
                TurnUnderstanding.resolve(row.getString("request"), hasAttachment = !row.isNull("attachment"),
                    previousWasResearch = false, hasEarlierTurn = turns.length() > 0, confirmed = facts)
            } catch (e: Exception) {
                errors++
                println("FAHM\t$id\tERROR\t${e.javaClass.simpleName}")
                return@forEach
            }
            println("FAHM\t$id\t${plan.intent.name}\t${plan.route.name}\t${plan.tools.joinToString(",")}\t${plan.context.name}\t${plan.contradiction}")
        }
        println("FAHM_DONE rows=${rows.size} errors=$errors")
    }
}
