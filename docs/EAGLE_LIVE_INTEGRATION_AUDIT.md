# Eagle Live integration audit — candidate (not accepted for production)

Baseline: `fbc0ee9c8d0f9a77f50140feda523bf941e9ddcf` (voice-link-v3 5d). Owner reported that the gallery opened once, then subsequent commands and counting did not work. No device log or real cloud session trace was available, so the exact observed failure is not certified.

## Source findings

- `LiveRoutineOpen` dispatched a short allowlist directly; other turns went through `ChatTurn.run` and two additional approvals. This explains divergent behavior and masks core-provider failures.
- Firebase Android SDK `ai-logic/firebase-ai/.../type/LiveSession.kt` on main, blob `46e8176c998e1c35a3438db44578500391d10470`: `processModelResponses` maps synchronous function handlers inside the receive collector and explicitly does not support tool cancellation in that convenience API. This is reference-source evidence, not a verified copy of the installed artifact.
- Google API reference: https://firebase.google.com/docs/reference/kotlin/com/google/firebase/ai/type/LiveServerContent — transcription independent of model turns. https://ai.google.dev/gemini-api/docs/live-api/tools — Gemini 3.1 Live synchronous tool responses.
- Existing `ModelProviderFactory` relies on DeepSeek credentials. `GeminiFallbackProvider` intentionally returns a no-tools backup answer. A working Firebase connection is not evidence that the separate tool-capable provider is available.
- Previous tests did not exercise a multi-command live session. Existing instrumentation UI tests expected the replaced legacy conversation entry.

## Candidate architecture and invariants

One receiver; one bounded serial tool worker; one serialized socket writer; independent capture/playback; foreground microphone service remains the owner of the session. All substantive calls use the same ChatTurn/permission pipeline. No production call uses the old allowlisted fast path. Only matching fresh microphone transcript or exact owner confirmation authorizes dispatch; never use a model-proposed command alone as authorization. One user-approved session choice permits speaking requested results through Google or keeps per-result approval. Raw tool payloads are not sent to the voice interface. Existing core and external-action gates stay intact. No action is replayed on reconnect. Session conversation history stays ephemeral and survives a transport reconnect. Approval notification does not approve an undisplayed payload.

## Acceptance evidence required

1. JVM transport/authorization/cancellation/order/PCM-fence tests, including open → count → next command, delayed transcript, stale approval, duplicate ID, cancellation, and 150 consecutive calls.
2. Android instrumentation: actual ChatTurn and actual local open_app, screen_read, arithmetic on emulator with a scripted LLM (no external service or private data); composer UI transition/draft continuity.
3. Real device, real configured Firebase and DeepSeek: continuous photo-gallery opening, actual visible photo count or honest insufficient visibility, next command while outside Eagle, audible results, owner Stop, network disruption/recovery. This cannot be certified by JVM/emulator fixtures or APK assembly. Do not call the candidate accepted until device evidence exists.

## Audit follow-up: 2026-12-01 — owner six-point acceptance gate

V4 emulator run 46678609554 attempt 2 completed 33 tests, one failure: the actual accessibility service did not bind, before the three-command acceptance scenario. Logcat showed secure-setting changes, not successful connection. This is not proof that the failure was caused solely by the manifest. The official Android service declaration exports the service while retaining the system-only BIND_ACCESSIBILITY_SERVICE permission. This candidate aligns the manifest with that declaration and checks system discovery and actual settings readback in the test. No test assertion was removed.

The original V4 JUnit XML contains 1268 tests, zero failures/errors, one skipped. Lint XML contains MissingPermission at LiveVoiceService:198 and InvalidFragmentVersionForActivityResult at CleanChatScreen:26. The new candidate checks RECORD_AUDIO immediately before transport startup and pins compatible Fragment 1.8.5; these fixes require fresh Lint evidence, not merely a green build. No production setting or signing key changed.

The existing UI confused connection with readiness and could report listening when Android silenced the microphone or a tool/response was pending. New status is derived from successful microphone frame submission, Android silencing, actual playback queue and tool state. "Listening" is local transport evidence, NOT proof that Google heard/understood an utterance. Status is surfaced in the existing notification and chat composer.

Outstanding release blockers (not waived):
- The transport gates microphone sends while the synchronous tool call is busy. This means it does NOT yet receive new spoken commands during long research/execution. An independent authorized capture/command path and ordered queue or safe interruption design must be validated before claiming that capability.
- Google documents an approximately 10-minute WebSocket lifetime and session resumption. The current reconnect path only makes a limited number of attempts and does not resume server context. A session-resumption implementation must deduplicate side effects across reconnect and be tested before enablement.
- 120-second tool deadline may abort lengthy work. Long-running tasks need the existing background execution engine with a tested completion notification/voice result and no duplicate execution.
- Android can silence microphone capture while another privacy-sensitive application or call uses it; physical device/OS/network limits cannot be removed by code. Do not misrepresent this as continuous listening.
- Current Firebase Live model gemini-3.1-flash-live-preview is listed by Google as supported, free-tier eligible, but preview without SLA. Keep it until a validated alternative is justified; no paid service enabled. Current core provider readiness and actual Firebase App Check connection must be proven separately.
- Required device acceptance: at least a 30-minute session crossing connection renewal, open multiple apps, visible gallery count with evidence or honest insufficiency, research followed by additional instructions, foreground/background transitions, mic contention/recovery, network change and owner Stop. Each result must be backed by device event timestamps, not mocked model claims.
Sources: https://firebase.google.com/docs/ai-logic/models ; https://firebase.google.com/docs/ai-logic/live-api/sessions ; https://developer.android.com/media/platform/sharing-audio-input ; https://developer.android.com/guide/topics/ui/accessibility/service .
