# TOMORROW_PLAN — Ignacio Quality System

## Verified baseline
- Room file-database persistence and in-memory round-trip tests were added to IntegrationTest.kt; CI success is not yet certified.
- Image-routing decision checks call the real ProviderRoutingPolicy.order implementation.
- SmartRouter creates concrete transports internally, so network fallback tests cannot reliably inject isolated fake providers.
- Existing Robolectric UITest is an activity declaration smoke test, not a Compose send/copy interaction test.
- Do not call the quality system production-ready until mandatory tests and release rules have verified green runs.

## Priority 1 — Testability of SmartRouter
1. Introduce constructor injection for a provider registry, credential lookup, cooldown clock and settings without changing production routing.
2. Keep the current Context constructor for production compatibility.
3. Add MockWebServer tests: Groq HTTP 500, DeepSeek HTTP 200, verify exact request count, provider order and returned answer.
4. Verify image marker goes only to Gemini even when Groq is enabled; fail closed when Gemini is unavailable.

## Priority 2 — UI and ViewModel behavior
1. Extract the submit state transition into a testable collaborator or inject a fake AgentRuntime into ChatViewModel.
2. Set up Robolectric + Compose test rule only if stable in CI; otherwise use ViewModel with test dispatchers and a real temporary Room database.
3. Assert send clears input and persists the user message, and that invalid/missing credentials preserve the draft with an actionable error.
4. Add copy action UI test when Compose test infrastructure is available.

## Priority 3 — CI qualification
1. Replace contract-only and skipped scenarios with production-behavior assertions.
2. Establish clean baseline and run deliberate compile and unit-test mutations; archive XML and raw logs.
3. Measure coverage with JaCoCo or Kover; publish exact numerator, denominator and skipped counts.
4. Gate APK creation on mandatory tests; test release artifact signature and installability.
5. Update MORNING_REPORT.md from completed GitHub Actions evidence only.

## Acceptance
No claims of green status, completed coverage, or APK readiness without matching successful CI run SHA and artifacts.
