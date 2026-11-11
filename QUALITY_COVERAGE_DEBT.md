# Quality Coverage Debt — evidence-based register
Updated 2026-11-11. CLOSED requires green CI plus negative/mutation verification; a test file alone is not closure.

| Gap | Status | Evidence / remaining requirement |
|---|---|---|
| Routing | OPEN | IntegrationTest.http500FromGroqFallsBackToDeepSeek and bothProvidersFailWithArabicUnavailableMessage exist; HTTP MockWebServer and mutation proof absent |
| Approval | OPEN | SovereignPolicyEnforcerTest expiry/replay/denial cases exist; mutation and side-effect path proof absent |
| Memory / Tasks | OPEN | IntegrationTest.queuedTaskSurvivesFileDatabaseReopen and interruptedTaskRequiresReviewAndRecoveryIsIdempotent exist; process death and mutation proof absent |
| Key Leakage | OPEN | SecretRedactorTest plus negative-lookahead fix; CI retest and comprehensive output-path audit required |
| UI / Audio / Camera | OPEN | ChatViewModelTest.submitClearsInputAndEnqueuesDeferredTask added; real device audio/camera and Compose clipboard tests outstanding |
| Mutation Testing | OPEN | No verified Android-compatible PIT integration or killed mutation score. Run on critical classes after compatibility review. |

Physical device testing is required for microphone/camera hardware; JVM/Robolectric cannot certify it. JaCoCo reports line coverage, NOT mutation effectiveness. Do not declare 4/5 CLOSED without executed negative evidence.
