# Ignacio Quality Gate — Coverage Evidence Register
Updated: 2026-11-11. Status is evidence-based; a green CI run is not proof of full coverage.

## 1. Provider routing — OPEN
Tests: IntegrationTest.http500FromGroqFallsBackToDeepSeek, bothProvidersFailWithArabicUnavailableMessage, injectedRouterNeverSendsImageToTextProvider.
Reason: transport injection exists, but MockWebServer HTTP-boundary and deliberate fallback mutation have not been executed.
Residual risk: provider-specific HTTP behavior may differ from fake transports.
Alternative: add MockWebServer transport tests and run mutation variant in isolated CI.

## 2. Approval — OPEN
Tests: SovereignPolicyEnforcerTest.missingSmsTokenRejectedAtInvocationBoundary, missingCallTokenRejectedAtInvocationBoundary, tokenForAnotherToolCannotAuthorizeSms, expiredTokenRejected, approvedTokenIsSingleUse.
Reason: no executed mutation proving the suite fails when token enforcement is removed; device side effects not tested.
Residual risk: unexpected tool call path bypass.
Alternative: mutation suite plus instrumented Android tests.

## 3. Memory and tasks — OPEN
Tests: IntegrationTest.queuedTaskSurvivesFileDatabaseReopen, interruptedTaskRequiresReviewAndRecoveryIsIdempotent, roomRepositoryPersistsSubmittedChatAcrossDatabaseReopen.
Reason: process-kill simulation and recovery mutation have not been run.
Residual risk: actual process death may differ from database reopen.
Alternative: instrumented kill/restart scenario and recovery mutation.

## 4. Secret leakage — OPEN
Tests: SecretRedactorTest.redactsMockProviderSecrets, diagnosticExportDoesNotContainMockKey.
Reason: redaction is not yet audited across every output path; deliberate sanitizer mutation has not been run.
Residual risk: unhandled error paths or new credential formats.
Alternative: centralize all error presentation/logging and run mutation/security tests.

## 5. UI, voice, camera — OPEN
Reason: ChatViewModel.submit() is coupled to real providers and repository; no deterministic submit test or actual Compose clipboard test yet. Audio capture and camera hardware cannot be validated by JVM CI alone; no AudioCapture/CameraProcessor classes found in reviewed paths.
Residual risk: user input and actual device behavior may regress despite JVM tests.
Alternative: introduce injected chat/runtime dependencies, add Robolectric submit and clipboard tests, then physical-device tests for voice/camera.

## Mutation testing — OPEN
No PIT or Android-compatible mutation run completed; killed/total and score are UNKNOWN, not 0% and not an estimate.
Required gate: run mutations for SmartRouter, SovereignPolicyEnforcer and PersistentTaskEngine, require >=70% killed before declaring mutation coverage certified.

## Release policy
Never claim CLOSED without executed green tests and negative/mutation evidence. Never count ignored or skipped tests as passed. CI success proves the configured gate executed, not full product readiness.
