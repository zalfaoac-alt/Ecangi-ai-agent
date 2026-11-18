# Ignacio Local-Sovereign v6.7.0 — llama.cpp GGUF architecture

Baseline: 57284caadb145f3dc9d9ca2d205130c5b95e39cd.
Integration branch: clean-v2/local-sovereign-inference-web-preview-20261119.

## Native engine and format
* Library: dev.ffmpegkit-maintained:llama-android:0.1.1 (MIT), prebuilt native llama.cpp CPU/NEON AAR for arm64-v8a, from Maven Central. Native libraries are packaged into the APK; no source compilation with NDK is required in Ignacio CI.
* Implementation: LocalGgufRuntime holds a process-local LlamaModel, using Llama.loadModel, Llama.complete and Llama.releaseModel with a coroutine Mutex to serialize access to the native context.
* Runtime CPU parameters: contextSize=2048, threads=4, gpuLayers=0, maxTokens=384.
* User picks an actual .gguf model with Android SAF. LocalModelStore verifies magic GGUF, minimum size, total byte count, and SHA-256, then atomically moves it into private app storage. No model is silently downloaded.
* The model weights are NOT bundled inside the APK: even 0.5B quantized models are hundreds of MB, exceed reasonable app size, and may have separate redistribution licenses. The engine, not weights, is compiled into the APK.
* Compatibility: project targets Android API 26+, native AAR contains ARM64 only, a suitable quantized GGUF model must be imported. CPU speed/memory requires physical-device testing.
* Compatible starting point: Qwen2.5-0.5B-Instruct-GGUF, Q4_K_M (https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF).
* No mandatory Groq/DeepSeek/Gemini key for primary chat or tool orchestration. The configured LLM provider uses a local llama.cpp model. If not installed, it reports missing model without silently falling back to cloud.

## Retrieval
* OpenSearxResearchTool queries the owner-configured public HTTPS SearXNG /search API, with an existing public keyless fallback if unavailable.
* WebPageReaderNativeTool fetches only public HTTPS pages, using DNS/public-IP checks and no redirects; only successfully read excerpts are stored through OfflineMemoryIndex.indexPublicWebExcerpt in SQLCipher-backed Room.
* Text vectors are deterministic lexical 256-dimensional hashing, NOT neural embeddings. Page text is labelled UNVERIFIED_PUBLIC_WEB.
* Web search is NOT offline; search queries and visited site requests are sent to public services, not commercial LLM providers.

## Attachments
* AttachmentPreviewRow displays local SAF image/PDF thumbnails before sending, with an independent Remove per URI; files stay selected until Send. Generic intake OCR is local and does not invoke Gemini/DeepSeek in sovereign mode.

## Presentation
* ChatPresentation strips recognized technical-only lines from assistant bubbles. Full internal task receipts remain in the encrypted ledger. Unbounded arbitrary model strings cannot be perfectly filtered by regex alone, so status is verified by targeted unit tests and requires device acceptance.

## Verification
1. CI testDebugUnitTest, lintDebug, assembleDebug, Upload APK (GitHub run is the only authority for success).
2. Android 15: install signed APK, import GGUF, switch to airplane mode, ask a question, verify no network request and sensible output.
3. Confirm model import SHA-256, reimport replacement, restart process, and SQLCipher open/readback.
4. Confirm tool call approval gating; test denial, file selection preview/remove, SearXNG fetch/index; verify internal-vs-chat redaction.
5. ABI is arm64-v8a; model latency and RAM usage have not been verified by CI.

## Sources
* https://github.com/ffmpegkit-maintained/llama-android
* https://central.sonatype.com/artifact/dev.ffmpegkit-maintained/llama-android
* https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md

## No cloud LLM fallback
CleanChatViewModel, UnifiedTaskEngine and AutonomousTaskWorker all use LocalGgufProvider for their LLM execution path. GeminiSemanticMemory and the index_approved_semantic_memory tool are not registered in the Local-Sovereign task engine; an approved fact is indexed with OfflineMemoryIndex only. Old provider implementations remain in repository history for compatibility but are not used by this branch's primary chat or task engines.
