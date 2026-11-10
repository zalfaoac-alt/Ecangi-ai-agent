# Ignacio Quality Gate — Unverified Coverage Register
Status: OPEN. This is NOT a certificate of functional coverage.
Recorded: 2026-11-11.

## Why this register exists
Legacy `RegressionTest.kt` and `FullRegressionTest.kt` mixed a small number of policy assertions with numerous `@Ignore` / `Assume.assumeTrue(false)` placeholders. Their presence did not test the behavior named in those cases. The placeholders must not be counted as passing or verified tests. Behavioral tests that exercise production code remain in IntegrationTest, ProviderRoutingPolicyTest and other active suites.

## Required evidence before claiming coverage
- ChatViewModel: send, input clearing, persistence and error display under deterministic transport.
- Memory: save, search, deletion and database restart through production repository APIs.
- Approval gate: deny/approve persistence, exact action gating and no side effect before approval.
- External tools: SMS, phone, contacts, web search fallback and idempotency with injected Android services/network.
- Gemini: failure handling, image size compression and video routing without text-provider downgrade.
- Notifications: persistence and 50-item cap through actual repository.
- Settings: API key persistence and restart without credential disclosure.
- Clipboard: actual Android clipboard operation with long text.
- Task engine: checkpoint/restart and duplicate action prevention.
- Localization: actual Arabic rendering and error messaging.
- Security: credential leak scanning, permission review and dependency audit.
- Release: SHA-256, commit identity, JUnit evidence and on-device acceptance.

## Release policy
An untested feature must be explicitly marked UNVERIFIED in the release report. Never replace missing behavioral evidence with a tautology or a skipped test disguised as success. The mandatory JUnit suite must execute at least one test and have zero failures and zero skipped tests. This ensures test integrity but does NOT establish full feature coverage. Complete the above tests before certifying production readiness.
