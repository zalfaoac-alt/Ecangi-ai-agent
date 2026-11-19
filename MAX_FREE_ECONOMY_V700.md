# Ignacio 7.0.0 — Free-Tier-First Financial Control

Baseline: 6.9.0 commit c533762c749351ed3e6dc41441f53d7f0ddccc55; CI 44430160678 was SUCCESS.
New branch: clean-v2/max-free-financial-escalation-v700-20261119.

## Core correction
6.9.0 AUTO could invoke a chargeable DeepSeek/OpenAI API on the mere presence of a key. 7.0.0 replaces this with explicit free-only candidate selection. Paid APIs never run automatically, in ONLINE or AUTO, and no paid activation/purchase/payment tool was added.

Free candidate providers: OpenRouter Free Models Router (fixed model openrouter/free); Groq free-plan model openai/gpt-oss-120b; Gemini free-plan model gemini-2.5-flash-lite. Automatic routes are disabled by default and each needs a saved encrypted API key plus separate explicit account free-plan attestation and permission to send prompts/context to the provider.

The app cannot independently verify a vendor account is genuinely no-charge. Owners must not enable Groq/Gemini if the provider account bills for API calls. Free route order is user-selected first, then other enabled choices, each tried once per model round. OpenRouter's published free-model cap of 50 attempts/day is enforced with synchronized persisted accounting. Failures trigger cooldown and free alternative selection. AUTO falls back to GGUF if installed, without loading GGUF into RAM when a cloud response succeeds. OFFLINE never sends cloud requests, and ONLINE never executes a paid fallback.

Existing external/legal/financial commitments still require explicit owner authorization. Existing SAF, MediaStore, Gmail OAuth and public web tools are unchanged. If no model can execute, the task returns source-linked paid options without incurring charges.

## Financial escalation comparison
The snapshot below was checked against official published rate pages on November 19, 2026. Sample cost assumes 1000 uncached input + 500 output tokens. Estimated rank is strictly by sample API token cost, NOT measured intelligence, latency, or overall ROI.
1. Gemini 2.5 Flash-Lite: USD 0.10 input and 0.40 output per million; sample USD 0.00030. https://ai.google.dev/gemini-api/docs/pricing
2. DeepSeek Flash peak: USD 0.30 input and 1.20 output per million; sample USD 0.00090. https://api-docs.deepseek.com/quick_start/pricing/
3. OpenAI GPT-4.1 mini: USD 0.40 input and 1.60 output per million; sample USD 0.00120. https://developers.openai.com/api/docs/models/gpt-4.1-mini

Actual pricing/availability may change, extra tools can be billed, and providers may apply other taxes or fees. No paid service is activated in this version; a future implementation must require a hard USD ceiling and explicit confirmation before any paid request.

## Verification
GitHub Actions must pass unit tests, lint and APK build. Check that the APK includes arm64 llama, ggml and SQLCipher native libraries. Real Android15 free-provider authentication, account billing protections, rate-limit failover and local GGUF behavior require on-device validation before production certification. This change deliberately excludes hidden senses / audio / screen-perception features.
