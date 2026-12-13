package org.ecangi.agent.iaaa.selfcheck

/** Regression history is immutable evidence plus separately identified future observations. */
internal object AuditRegressionRegistry {
    enum class State { KNOWN_INTERMITTENT }
    data class Cohort(val id: String, val failures: Int, val runs: Int) {
        init { require(id.isNotBlank() && failures in 0..runs && runs > 0) }
    }
    data class Entry(val id: String, val state: State, val baseline: List<Cohort>) {
        fun occurrences(additional: List<Cohort> = emptyList()): Pair<Int, Int> {
            val recorded = baseline + additional
            val byId = recorded.groupBy { it.id }
            require(byId.values.all { it.distinct().size == 1 }) { "Conflicting observations for the same cohort" }
            val unique = byId.values.map { it.first() }
            return unique.sumOf { it.failures } to unique.sumOf { it.runs }
        }
    }

    val stopLateAnswer = Entry("android.stop-late-answer", State.KNOWN_INTERMITTENT, listOf(
        Cohort("49173063434/API34/original", 1, 1),
        Cohort("49175353651/API34/3397a17f", 0, 20),
        Cohort("49175353651/API34/e5f6d8db", 0, 20),
        Cohort("49176693916/API34/shared", 0, 6),
        Cohort("49176693916/API34/separate", 0, 6)
    ))
}
