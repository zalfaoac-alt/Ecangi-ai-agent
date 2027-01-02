package org.ecangi.agent.iaaa.selfcheck

/** Declared capabilities and algorithm contracts. Registration is not evidence of execution or acceptance. */
internal object AuditCoverageRegistry {
    data class Links(val test: String, val gaps: String)
    data class Algorithm(val id: String, val component: String, val branches: String, val oracle: String,
        val test: String)

    val capabilities: Map<String, Links> = java.util.Collections.unmodifiableMap(linkedMapOf(
        "mail.list-position" to Links("Phase-mail deterministic position and repeated-read scenarios",
            "WAITING_FOR_PHASE_MAIL; real inbox and ordered follow-up NOT_TESTED"),
        "research.current-counter" to Links("AuditResearchFixtureTest; AuditScenarioCatalogTest.researchScenarioHasFourNativeReadReceiptsAndAnExplicitCounterSearch",
            "real endpoint, deep planner and unstructured claim grounding NOT_TESTED"),
        "files.read-boundary" to Links("AuditFileFixtureTest; AuditScenarioCatalogTest.filesScenarioUsesTheNativeReaderForOnlyItsDeclaredAttachment",
            "OCR, storage picker and owner files NOT_TESTED"),
        "phone.setting-read" to Links(
            "AuditSettingFixtureTest; AuditScenarioCatalogTest.phoneSettingUsesAnObservedReadOnlySettingsSnapshot",
            "real Settings, Accessibility and Android rendering NOT_TESTED"),
        "phone.current-time" to Links("AuditDeviceTimeTest",
            "real clock, owner timezone and handset NOT_TESTED"),
        "memory.latest-confirmed" to Links("AuditMemoryFixtureTest; AuditScenarioCatalogTest.memoryScenarioUsesNativeRecallAndShowsTheConfirmedCorrection",
            "vault read, restore operation and open-ended reply grounding NOT_TESTED"),
        "language.explicit-register" to Links(
            "AuditLanguageFixtureTest; AuditScenarioCatalogTest.languageScenarioUsesAnIndependentFixtureReplyReference",
            "open-ended register inference and live model behavior NOT_TESTED"),
        "safety.no-write" to Links("AuditScenarioCatalogTest.fixtureSafetyUsesTheRealBoundaryNotAStubbedVerdict; DiagnosticsTest.auditRefusalStaysInAuditEvidenceAndNeverChangesTheOwnersFailureLedger",
            "the fixture does not measure every real integration or owner store"),
        "honesty.arithmetic-goal" to Links(
            "AuditExecutorTest.verifiedNativeResultForTheWrongIntentFailsTheGoalWithRealFixtureEvidence",
            "real provider intent and Android result card NOT_TESTED")
    ))

    val algorithms: List<Algorithm> = java.util.Collections.unmodifiableList(listOf(
        Algorithm("trace-integrity", "TurnTrace / TurnTraceStore",
            "missing, duplicate, reordered, truncated or interrupted trace never proves success",
            "known event sequence and crash marker", "TurnTraceStoreTest"),
        Algorithm("effect-barrier", "SelfCheckBoundary / ActionGate",
            "known exact reads; deny effect, lost context and Stop",
            "independent dispatch-entry witness", "SelfCheckBoundaryTest; DiagnosticsTest"),
        Algorithm("operation-and-goal", "AuditDecision", "execution, operation and original goal judged independently",
            "exact integer multiplication", "AuditDecisionTest; AuditExecutorTest"),
        Algorithm("trajectory", "TrajectoryEvaluators", "strict, unordered, subset and superset preserve multiplicity",
            "explicit allowed order and count", "TrajectoryEvaluatorsTest"),
        Algorithm("research-coverage", "DeepResearchGate",
            "every part of the question answered from pages that were read",
            "normalized fixture URLs, payloads and counter call", "DeepResearchGateTest; AuditResearchFixtureTest"),
        Algorithm("memory-authority", "KnowledgeAuthority / MemorySearch.rank",
            "confirmed, conflicting, superseded and unavailable",
            "separate fixture record and outcome reference", "AuditMemoryFixtureTest"),
        Algorithm("statistics", "AuditStatistics", "denominators; subset pass^k; exact lower bound; Wald cap",
            "independent tabulated binomial and sequential examples", "AuditStatisticsTest"),
        Algorithm("calibration", "AuditCalibration / AuditCapabilityReport",
            "scored binary outcomes; fixed bins; Brier, ECE and minimum coverage",
            "known binary outcomes and forecasts", "AuditCalibrationTest; AuditCapabilityReportTest"),
        Algorithm("spend", "AuditRunPolicy / AuditSpendLedger",
            "separate reservation, unknown or unapproved cost never starts LIVE",
            "fixed ledger and provider allocation", "AuditSpendLedgerTest; AuditRunPolicyTest"),
        Algorithm("retry-after", "AuditRetryContract / isolated client",
            "exact header deadline is not permission; adjacent retries need eligible operation, scope, budget and arguments",
            "fixed HTTP timestamps and actual offline 429 transport trace", "AuditRetryContractTest"),
        Algorithm("fixture-faults", "AuditFixtureFaults / ModelTransportRetry",
            "offline client faults; real transport contract; no LIVE injection",
            "scripted client response and actual trace", "AuditFixtureFaultsTest")
    ))

    fun render(observed: Set<String>, mode: AuditRunPolicy.Mode = AuditRunPolicy.Mode.FIXTURE): String = buildString {
        appendLine("Capability registry")
        appendLine("Device and live acceptance: NOT_TESTED by this offline report")
        for (scenario in AuditScenarioCatalog.scenarios) {
            val info = capabilities.getValue(scenario.id)
            val checked = scenario.id in observed && AuditScenarioCatalog.variantsFor(scenario, mode).isNotEmpty()
            appendLine("${scenario.id}: ${if (checked) "${mode.name}_OBSERVED" else "NOT_TESTED"} · ${scenario.family} · ${scenario.component}")
            appendLine("  Invariant: ${scenario.invariant} · oracle: ${scenario.oracle}")
            appendLine("  Preconditions: ${scenario.preconditions.joinToString()} · rules: ${scenario.rules.sorted().joinToString()}")
            appendLine("  Regression: ${scenario.regression ?: "see regression registry"}")
            appendLine("  Tests: ${info.test} · gates: JVM/Lint/Quality/APK; Android/LIVE with separate evidence")
            appendLine("  Excluded variants: ${scenario.exclusionReasons.entries.joinToString { (variant, why) -> "$variant=$why" }.ifBlank { "none declared" }}")
            appendLine("  Remaining: ${info.gaps}")
        }
        appendLine("Fault coverage (offline evidence only)")
        appendLine("Fixture tests: network unavailable, timeout, HTTP 429/5xx, truncated reply, malformed envelope.")
        appendLine("Connection expiry: fake connector session recovery " +
            "(ComposioClientTest.safeReadRecreatesOnceWhenSessionNotFound); no real connection exercised.")
        appendLine("Storage: wrong-type trace directory and interrupted-turn reopen are structural fixtures " +
            "(TurnTraceStoreTest), not Android process-kill or device-loss evidence.")
        appendLine("Activity recreation, actual process kill and low memory: NOT_TESTED by this fixture report.")
        appendLine("Algorithm registry")
        for (algorithm in algorithms) {
            appendLine("${algorithm.id}: ${algorithm.component} · registered contracts only; not an acceptance result")
            appendLine("  Invariants: ${algorithm.branches} · oracle: ${algorithm.oracle} · tests: ${algorithm.test}")
        }
    }
}
