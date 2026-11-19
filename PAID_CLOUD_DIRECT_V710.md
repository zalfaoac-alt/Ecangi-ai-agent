# Ignacio 7.1.0 — paid cloud direct / research / owner device agency

## Control baseline
- Parent: 7.0.0 successful commit cbbaa36f5863400ea14e13c849c1603a99de5247.
- Working branch: clean-v2/paid-cloud-speed-research-agency-v710-20261119.
- The optional free-provider classes and llama.cpp native libraries remain in the repository/APK but are NOT in the active model routing path. The cloud-only router never imports or checks the installed local GGUF.
- Only the owner's selected Gemini, DeepSeek or OpenAI-compatible metered provider is invoked; no automatic retries or provider switching because such retries may duplicate charges.

## Metered API authorization
- A saved API key alone NEVER activates spending. Settings include a two-stage owner approval for the exact provider/model and a daily cap of 5, 10, 20 or 50 attempted API calls per UTC day.
- The counter is reserved BEFORE each network call, including failures. This is NOT a dollar ceiling. Token/tool billing depends on provider pricing, prompt length, response size, and account terms.
- Configure a hard account-side spending cap at the provider. This app neither purchases credits nor updates billing or subscriptions.
- The code cannot prevent expenses incurred outside this app or guarantee a provider charges no more than a stated amount. On-device approval and real provider billing are not verified by CI.

## Search
- First built-in public SearXNG candidates: https://searx.be and https://search.ononoki.org; optionally the owner's validated custom HTTPS instance first.
- A bounded sequential JSON API attempt for each; 429 stops SearXNG rotation rather than attempting to evade service limits. Fallback to the existing independent keyless public web search.
- Public instances may disable JSON or serve CAPTCHA; no host is promised online or usable at all times. SearXNG results are only leads; extracted HTTPS page text is indexed via OfflineMemoryIndex / SQLCipher Room.
- Official SearXNG search API documentation: https://docs.searxng.org/dev/search_api

## Cross-signal synthesis and output
- A research request requires the native search_and_index_public_web tool and receives explicit system instructions to separate evidence, cross-source reasoning, gaps/bottlenecks, unconventional testable opportunities, and uncertainties.
- Never equate source retrieval with verified market opportunity or guaranteed investment return. Unavailable sources must be disclosed.
- ChatPresentation hides common machine status traces, tool IDs and internal think tags, without modifying encrypted audit records.

## Owner device agency
- New read-only inspectors list large image/video files through MediaStore and size-ranked files in the owner-selected SAF tree. Files can only be manipulated within Android's grants.
- New MediaReviewActivity allows one Android system batch approval for owner-selected photo/video Trash/Delete, not one dialog per file. Exact duplicate management and SAF move/delete tools remain.
- Navigation tool opens installed apps or Android settings using Intents when the OS permits. AccessibilityService can perform one visible, non-password, exact-node click/scroll/type action, after an explicit owner's command, with active-package verification. Touch-interaction events interrupt the service when Android delivers them; no 100% hardware-interruption guarantee exists without real-device tests.
- Financial, legal and third-party commitments remain behind explicit persisted two-step owner approval.

## Verification and limitations
- Require successful GitHub Android Unit Tests, Mobile Security Audit, JaCoCo, Lint, assembleDebug and upload.
- Verify actual APK filename, validity, native arm64 libraries, version, package and signing compatibility.
- Device tests needed: paid OAuth/API key acceptance and billing cap, no GGUF load, live SearXNG failover, MediaStore permissions + batch consent, SAF moves/deletes on a test folder, Accessibility manual touch interruption, app launches from foreground/background.
- CI success cannot certify crash-free runtime, instant response, full user file access or 100% reliability.
