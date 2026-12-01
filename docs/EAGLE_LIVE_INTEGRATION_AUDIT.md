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
