# GPT device contract suite

Base: 87a67a69543834614b3af5dbbdcc5d3ce4629fac. Disposable clean Android installation only.

- DeviceChatContractsTest: empty provider response → visible error and Retry → one answer; persistent indicator and cancellation; latest-message correction; private temporary chat rejects native memory writes and leaves no history, notes, facts or summaries.
- Existing SilentTurnAcceptanceTest and ChatEndToEndTest greeting/Stop cases are reused, not weakened.
- DeviceApprovalContractsTest: production NativeToolOrchestrator, SessionToolApproval and ToolApprovalDialog; two local synthetic search calls share one approval and a new private recall requires another. It does not test a real web service.
- DeviceBlockedNotificationTest: actual Proactive.Worker, blocked Android notification channel and persisted blocked/sent markers.
- DeviceRestartContractsTest: actual local lesson and owner Stop; the CI script starts two instrumentation sessions, force-stops the app between them, and requires a different PID in the second. Running both methods in a single ordinary JUnit process proves persistence only, not process restart.
- Memory-origin answer label is deliberately not in this suite; it belongs to gpt/answer-label.

All model calls use test-only injection or local fixture tools, and the emulator is offline. No API key is included. Do not run on the owner's installation; tests modify disposable notification, chat and memory state.

LambdaTest: use the two APKs from the same CI artifact. Run the tests on a clean device; for strict restart proof execute the two named methods in sequence on the **same installation**, force-stop the app between invocations, and set instrumentation argument `eagleRequireFreshProcess=true` for the second. If the provider cannot preserve the installation between sessions, report that check NOT TESTED rather than calling it a process-restart pass.

The CI driver is `.github/scripts/gpt-device-contracts.sh`. Existing workflows on phase-c6-p2 must remain unchanged.
