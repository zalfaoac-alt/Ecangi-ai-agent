# Ignacio v6.3.0 — Retroactive Verification Audit
Status: IN PROGRESS / NOT RELEASED
Baseline: native-android-rebuild-v1

## Verified code findings (not inferred from CI)
- SettingsViewModel previously persisted keys without validating provider-specific formats. New ApiKeyFormat and tests introduced; CI outcome pending.
- GeminiProvider uses hard-coded `v1beta/models/gemini-1.5-flash:generateContent`, a potential source of HTTP 404; dynamic model discovery is NOT implemented.
- OpenRouterProvider hard-codes `cognitivecomputations/dolphin-mixtral-8x7b`; dynamic discovery is NOT implemented.
- DeepSeekProvider hard-codes `deepseek-chat`; request to eliminate *all* fixed model names needs provider-specific policy and fallback.
- SmartRouter already excludes blank credentials, routes image payloads exclusively to Gemini, and retries alternate providers for text; it currently does not validate response JSON against the agent's protocol.
- ProviderRouter is a second routing implementation, creating potential behavior drift.
- ProviderDiagnostics tests a request but does not yet persist/export structured, redacted HTTP diagnostics.
- app/build.gradle.kts currently declares versionName 5.3.0 despite later release naming; must reconcile before 6.3.0.
- CI success alone cannot establish Android on-device correctness, credential validity, or live provider model availability.

## Retroactive audit requirements
1. Inventory all tool registrations and compare against the supported-tool allowlist, permission policy, and sovereign approval gate.
2. Verify read-after-write and migration tests for Room, state restoration, and checkpoints.
3. Verify no sensitive credentials, raw personal content, or API response bodies enter exported diagnostics.
4. Validate image-only Gemini routing with offline test doubles; never fallback image to text-only provider.
5. Mock 401/404/429/5xx, invalid JSON, empty model lists, network loss, and recovery across all providers.
6. Test contact ambiguity, SMS/call approval tokens, replay/idempotency, and denied actions.
7. Verify lifecycle restart, Android permission denial, battery restrictions and foreground-service failure behavior.
8. Define benchmark suite and compare baseline against candidate before release.
9. Separate source review, unit-test pass, CI pass, artifact release, and device field verification.

## Blocking release gates
No v6.3.0 claim or APK label until six requested automation phases, feature flags and autonomy controls are implemented and tested. Live API checks require user-managed credentials and explicit diagnostic action; offline mocks are mandatory in CI.
