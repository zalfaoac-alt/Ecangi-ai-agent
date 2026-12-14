# ORDER 10 / Lane 1 — Gemini Live model check

Research snapshot: Dec 14, 2026, 1:20 PM (Asia/Beirut, order timestamp). All listed Google documentation accessed Dec 14, 2026. Public documentation verification only: no authenticated API request, credential access, billing, or runtime probe. Target service is Gemini Developer API, NOT Vertex AI. VERIFIED means documented, not a guarantee of access for the owner.

## Exact model verdicts

| Exact identifier | Status | Evidence |
| --- | --- | --- |
| gemini-4-live | VERIFIED — current documented Live model | G1, G2, G6 |
| gemini-3.8-live | VERIFIED — previous-generation stable Live model, still listed | G1, G6 |

No substitution needed. G1 recommends upgrading 3.8 Live to 4 Live; that does not invalidate its specified fallback role. Gemini 4 Live Translate is a distinct identifier, not the conversational model. G3.8 is also GA on Google Cloud (G8), but its Vertex endpoint/credential/quota must not be imported into the Developer API contract. The individual Developer API 3.8 model detail page did not load in this retrieval; G1 and G6 independently identify the exact model.

## Shared Developer API protocol (both models)

| Claim | Verdict | Source |
| --- | --- | --- |
| API version v1beta; raw WebSocket endpoint wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent | VERIFIED | G3, G4 |
| Direct API key authentication uses key query parameter; never log URL with key | VERIFIED (transport); redaction is Eagle requirement | G4 |
| Setup model resource models/gemini-4-live or models/gemini-3.8-live | VERIFIED (resource format + IDs) | G1, G3 |
| Setup sent first once; wait for server setupComplete before subsequent messages | VERIFIED | G3 |
| Native AUDIO response; input raw little-endian PCM16 16 kHz; output PCM16 24 kHz; input MIME audio/pcm;rate=16000 | VERIFIED | G4, G5 |
| Mono capture/playback | NOT FOUND as an explicit channel-count requirement in retrieved protocol excerpts; retain GL-SPEC mono design | G4, G5 |
| System instruction, realtime input/VAD, input/output transcription, compression and session resumption setup fields | VERIFIED | G3 |
| Resumption: sessionResumption enabled, use sessionResumptionUpdate.newHandle only when resumable; reconnect with handle; tokens valid 2 hours after termination in retrieved Developer guide | VERIFIED | G3, G7 |
| GoAway: timeLeft signals impending connection termination | VERIFIED | G3, G7 |
| serverContent.interrupted; interrupted turn ends with turnComplete rather than generationComplete; discard queued audio | VERIFIED | G3 |
| toolCallCancellation identifies cancelled calls by ID | VERIFIED; no guarantee of reversing completed side effects | G3 |
| Exact 120-second inactivity lifecycle in GL-SPEC item 7 | NOT FOUND in retrieved official Developer docs; G7 accessible snapshot crawled two weeks earlier. Do not confuse inactivity with 2-minute audio-video context limit. Newer official text may exist; verify before treating 120 s as provider guarantee. | G3, G7 |
| Without compression: audio-only 15 min; audio-video 2 min; connection about 10 min; compression extends context lifetime and resumption spans connections | VERIFIED (documented approximate/general limits, not uptime guarantee) | G7 |
| Gemini 4 fast mode omit thinking_level or MINIMAL supports NON_BLOCKING and BLOCKING; migration from 3.8 preserves the turn-completion and function behavior in fast mode | VERIFIED as documented | G2 |

The exact 120-second claim is not proven false; no CONTRADICTS-SPEC finding for either model ID. Retain graceful idle closure, no fabricated activity, no automatic replay, and independent Stop/receipt controls. Test real idle-close behavior with authorized project later. A provider resumption handle does not establish that an external action is safe to repeat.

## Published Developer API limits and pricing

- Gemini 4 Live: input token limit 131,072, output 65,536 (VERIFIED G2). Published standard TPM: free 65,000; Tier 1 250,000; Tier 2 600,000; Tier 3 15,000,000; RPM and RPD not set in that table (VERIFIED G9).
- Gemini 3.8 Live: exact current Developer API per-tier quotas NOT FOUND in retrieved G9; consult owner project AI Studio. Cloud G8 reports 128K/64K and project-specific concurrency on its own service only; not evidence of Developer API quotas.
- Both models: G6 lists free input/output, and paid rates in USD per million tokens: text input 0.75, audio input 3.00 (0.005/min), image/video input 1.00 (0.002/min), text output 4.50, audio output 12.00 (0.018/min). VERIFIED published rates, not owner-specific entitlement or invoice. Search grounding paid allowance 5,000 shared queries/month then 14/1,000, with documented daily limit 1,500 (G6, G9). No built-in paid grounding inferred for Eagle.
- Limits are project-based, not key-based (G9). No budget bypass or automatic billing. Actual model/voice/locale availability, exact owner quota, successful setup and audio output NOT_TESTED. Do not conflate free-tier listing with successful owner access.
- No GL-SPEC modification authorized. The only documentation gap identified for the requested protocol contract is the exact inactivity claim (and explicit mono specification); send to Claude for review.

## Official Google sources (all accessed Dec 14, 2026)

G1 https://aistudio.google.com/docs/models (Gemini 4 Live and Gemini 3.8 Live catalog entries; legacy ai.google.dev URL redirects).
G2 https://aistudio.google.com/docs/models/gemini-4-live (limits, fast mode and migration).
G3 https://aistudio.google.com/api-reference/live (WebSocket methods and message schemas).
G4 https://ai.google.dev/gemini-api/docs/live-api/get-started-websocket (direct API key endpoint and audio MIME example; older accessible snapshot).
G5 https://aistudio.google.com/docs/live-api (technical specifications).
G6 https://aistudio.google.com/docs/pricing#gemini-4-live and https://aistudio.google.com/docs/pricing#gemini-3.8-live (both published tariffs).
G7 https://ai.google.dev/gemini-api/docs/live-api/session-management (retrieved redirected guide; limits, handle lifetime and GoAway).
G8 https://docs.cloud.google.com/gemini/platform/models/gemini/3-8-live (Cloud only; GA release Sep 24, 2026, retirement Sep 25, 2027 or later).
G9 https://aistudio.google.com/docs/rate-limits (project-based limits, Gemini 4 Live table).

No forum posts or third-party sources used as verification evidence. No actual model session was started.
