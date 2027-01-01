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
    data class Registered(val id: String, val reference: String)
    val registered: List<Registered> = java.util.Collections.unmodifiableList(listOf(
        Registered("android.unsent-draft", "API 34 run 47713001502; CleanChatScreen input currently uses composition-only state; device lifecycle witness needed"),
        Registered("android.second-approval", "LiveWorkspaceAcceptanceTest.newApprovalClosesReadOnlyDetailsBeforeAnySecondWrite"),
        Registered("android.teardown", "API 35 run 47766597178; runDetachLifecycle history is not an isolated cause"),
        Registered("goal.arithmetic-wrong-operation", "AuditExecutorTest.verifiedNativeResultForTheWrongIntentFailsTheGoalWithRealFixtureEvidence"),
        Registered("android.stop-after-restart", "Persisted Stop and the actual attempted dispatch require device evidence"),
        Registered("mail.no-tool-answer", "WAITING_FOR_PHASE_MAIL; provider-backed intent and receipt need separate evidence"),
        Registered("mail.raw-json", "GmailReadSummaryTest.listShowsOnlyHeadersWithANewMarkerAndNeverIdsLinksOrBodies"),
        Registered("research.false-deep", "DeepResearchGateTest.researchPromptAloneCannotPassAcceptanceGate"),
        Registered("provider.budget-fallback", "SpendInterceptorTest.aBudgetStopIsNeverRetriedNorSentToTheFallbackProvider"),
        Registered("ui.untranslated-copy", "English base; ar/fr UI, and separate visual acceptance")
    ))

    fun lines(stopObservations: List<Cohort> = emptyList()): List<String> {
        val (failed, count) = stopLateAnswer.occurrences(stopObservations)
        return listOf("Regression registry",
            "${stopLateAnswer.id}: ${stopLateAnswer.state} ($failed/$count documented API 34 observations); not claimed fixed") +
            registered.map { "${it.id}: NOT_TESTED in this regression run · reference: ${it.reference}" }
    }
}
