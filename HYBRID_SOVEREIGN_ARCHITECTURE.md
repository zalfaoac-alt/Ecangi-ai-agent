# Ignacio Hybrid Sovereign 6.8.0 — implementation and test plan

**Baseline:** verified 6.7.0 at commit 123160c31426790ad28d638db6bfcba4b9321643 (GitHub Actions 44415586730: 279 / 279 JVM unit tests, lintDebug, assembleDebug, artifact upload passed).
**Branch:** clean-v2/autonomous-hybrid-sovereign-20261119
**Scope:** add an opt-in cloud brain and explicit hybrid switching; retain all llama.cpp/GGUF source, native libraries, and imported private model files.

## Mode behavior (tested by HybridPolicyTest)
- AUTO: on validated internet + selected provider API key, select the selected cloud endpoint. Otherwise select imported GGUF for CPU inference; display an actionable error if neither route is available. If the network drops while an OpenAI-compatible HTTP request is in progress, AUTO can fall back to GGUF, but the fallback model sees zero declared tools.
- ONLINE: require internet and the selected provider's stored key; no fallback or silent switch to another provider.
- OFFLINE: require the imported GGUF and declare zero model tools. No cloud HTTP request. Explicit slash web search is rejected. Local OCR and file selection can still run on device; local file/memory context is not uploaded.
- The mode selector in the main chat header applies immediately to **new** requests. Already running WorkManager tasks keep their routing snapshot.
- Local-GGUF model still **must be imported** by the user; model weights are not included in the APK.

## Cloud, credentials and privacy
The cloud REST adapter speaks OpenAI-compatible Chat Completions:
- Gemini: https://generativelanguage.googleapis.com/v1beta/openai/chat/completions
- DeepSeek: https://api.deepseek.com/v1/chat/completions
- OpenAI: https://api.openai.com/v1/chat/completions
- OpenAI-compatible custom HTTPS endpoints: owner-editable, bounded, public DNS/IPv4 only, no redirects, no URI credentials, no local addresses, no special ports.
- Models are editable with bounded identifiers; changing a provider does not expose or erase its saved key.
- All API keys are saved and read through existing GroqKeyStore using Android Keystore + AES encrypted shared preferences. New provider key alias: openai.
- Provider endpoints/models/mode use nonsecret shared preferences. No API key in the APK, logs, query strings or model prompts.
- **Privacy notice:** selecting cloud authorizes sending the current prompt, relevant recalled context and selected attachment text to that provider. No cloud inference takes place in OFFLINE.
- API billing, provider-specific tool-call compatibility and latency are not guaranteed; a successful HTTP response or test build does not verify the user's account/entitlements.

## Execution and boundaries
- UnifiedTaskEngine keeps its general-intent task engine and existing per-tool permission policy. Cloud mode exposes the registered read tools; writes/destructive actions use DurableOwnerApproval (explicit owner gate). Offline has no registered tools. An unapproved request is not executed or marked verified.
- AutonomousTaskWorker and fallback CleanChatViewModel responder also route through the same HybridBrainRouter.
- The pre-existing OpenSearxResearchTool only saves fetched public HTTPS source text to SQLCipher-backed Room through OfflineMemoryIndex, labelled UNVERIFIED_PUBLIC_WEB. It is not a fully anonymous service; a remote SearXNG instance sees the query. No LLM intermediary receives fetched pages unless the user chooses cloud mode.
- CleanChatScreen continues displaying local image/PDF thumbnails and individual Remove actions before Send. ChatPresentation now filters known technical-only lines as well as embedded machine receipts; audit records remain unmodified in Room.
- **No claim of absolute redaction:** arbitrary unconstrained model text can emulate a technical log outside the known patterns; manual acceptance and output-structure changes remain necessary to establish stronger guarantees.

## Required verification
1. GitHub CI: all testDebugUnitTest, lintDebug and assembleDebug steps must succeed.
2. Confirm debug APK contains arm64-v8a llama_jni, llama and ggml native libraries, sqlcipher and app DEX.
3. Android 15: set ONLINE, select provider/key/model, send simple request; inspect actual receipt and no credential leak.
4. Set OFFLINE, enable airplane mode, import compatible GGUF and ask a question; confirm no network call and no exposed model tool declarations.
5. Set AUTO with cloud credentials, disable network, ask a question with local GGUF; confirm fallback.
6. Test SearXNG JSON response, public page fetch, encrypted Room write/readback, truncated source handling.
7. Test attachment preview/remove and technical-receipt masking.
8. Check signing certificate compatibility and backup application data before replacing an older installed app. CI proves APK assembly, not physical device operation.

## Primary external references
- Gemini OpenAI compatibility: https://ai.google.dev/gemini-api/docs/openai
- DeepSeek Chat Completions: https://api-docs.deepseek.com/api/create-chat-completion/
- OpenAI Chat Completions: https://platform.openai.com/docs/api-reference/chat/create
- llama.cpp Android library: https://github.com/ffmpegkit-maintained/llama-android
- SearXNG search API: https://docs.searxng.org/dev/search_api.html
