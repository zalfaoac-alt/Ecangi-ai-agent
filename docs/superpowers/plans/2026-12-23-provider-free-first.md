# Provider Free First Implementation Plan

**Goal:** use multiple owner-approved free providers first, paid only after verified free unavailability and authorization.

**Architecture:** keep ModelProviderFactory, GeminiFallbackProvider.primary and the existing model adapter, model exam, ActionGate, local memory and credential storage. Add a fixed-slot registry (Groq, Cloudflare, OpenRouter, public-only Gemini) over the existing encrypted credential store; store each model+credential+authorization atomically. Scope automatic routing to the direct chat entry point and pin a provider on its first successful model turn to prevent replay / private transfer mid-task. Existing separately provider-bound background tasks remain unchanged. Other services classified trial/preview/uncertain in the research report remain disabled unless verified.

**Constraints:** existing provider-flexibility candidate is untouched; base 74ee9a2b01014bbbea3d436d01ed6dcc8c3c7bfa; no paid actions, changes to quality gates beyond branch trigger inclusion, merge, release, or APK. No secret in logs/backups. No bypass of refusals, no guessing quota from text, no loss of capability. Explicit owner confirmation of free-plan status and exact provider privacy share prior to usage; OpenRouter exact named free variant and provider max price zero plus ZDR. Gemini public query only, no memory or tools; do not intercept ordinary tool-capable requests. No fake claim live accounts verified.

- [ ] RED route contract: direct quota response may advance; policy refusal, malformed/ambiguous/partial responses terminal; only paid permission returns null for existing chosen paid primary; pin after first successful turn; cancellation/revocation terminal; public-only providers cannot receive private context or tools.
- [ ] Build and verify route and HTTP classification, no modification to existing fallback by default.
- [ ] RED registry tests for exact origin, fixed Cloudflare account path, OpenRouter named free models, paid price rejection, key/model binding, atomic save failure, eligibility.
- [ ] Reuse encrypted key storage for record and existing model exam. Add optional account parameter in meter for per-free-slot accounting; no parallel credential database.
- [ ] Add opt-in Free First panel inside existing provider dialog with masked fields, plan attestation, testing and full-context consent; enable paid fallback only through explicit owner authorization. Existing basic provider config remains.
- [ ] Wire direct user ChatTurn through a default-off optional route in GeminiFallbackProvider; generic background jobs and semantic judge continue their approved primary. Tests and localized UI.
- [ ] Test all official gates on one frozen separate branch, exact SHA evidence; independent GPT review.
