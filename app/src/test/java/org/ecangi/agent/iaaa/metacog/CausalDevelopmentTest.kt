package org.ecangi.agent.iaaa.metacog

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CausalDevelopmentTest {
    /** Consumed live IDs, manually structured from published question text only. Not held-out evidence. */
    @Test fun reportCalculatorCoverageOnConsumedDevelopmentQuestions() {
        val text = requireNotNull(javaClass.getResourceAsStream("/metacog/v2_development_forms.jsonl"))
            .bufferedReader().use { it.readLines() }
        val rows = text.map(::JSONObject)
        assertEquals(20, rows.size)
        assertEquals(20, rows.map { it.getString("id") }.distinct().size)
        val counts = rows.groupBy { it.getString("type") }.mapValues { (_, cases) ->
            cases.map { row ->
                val form = CausalForm.parse(row.getJSONObject("form").toString())
                assertNotNull("Form rejected: ${row.getString("id")}", form)
                val answer = form?.answer()
                when {
                    answer == null -> "unknown"
                    answer == row.getString("truth") -> "right"
                    else -> "wrong"
                }
            }.groupingBy { it }.eachCount()
        }
        println("P15-v2 calculator development only: $counts")
        // Require evidence of substantive coverage but retain rounded-gold disagreement and unknown in the report.
        assertTrue(counts.values.sumOf { it["right"] ?: 0 } >= 14)
        assertEquals(1, counts.getValue("ate")["unknown"])
    }
}
