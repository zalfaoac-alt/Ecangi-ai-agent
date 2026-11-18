# IGNACIO — Local Sovereign Inference & Open Research (v6.6.0)

Base commit: 57284caadb145f3dc9d9ca2d205130c5b95e39cd.
Feature branch: clean-v2/local-sovereign-inference-web-preview-20261119.

## Architecture
The main Clean V2 chat uses LocalLiteRTProvider instead of DeepSeekNativeProvider in UnifiedTaskWorker and AutonomousTaskWorker.
LiteRT-LM 0.16.1 from Google Maven is a real C++/native-backed on-device inference runtime. The Android Gradle project stays on Kotlin 2.2.20 with Java target 17. LiteRT-LM 0.16.1 carries Java 21 bytecode and therefore CI KAPT/Gradle runs on JDK 21; LiteRT-LM 0.17+ has Kotlin 2.4 metadata incompatible with this Kotlin baseline.

The user imports a compatible .litertlm model using Android's secure document picker. LocalModelStore copies it into app-private filesDir/local_models/selected.litertlm, hashes and validates its size, then records its fingerprint locally.
LocalLiteRTRuntime owns a single CPU executor and loads the model off the main thread; it reuses the Engine for chat tasks and constructs a new Conversation for each model call. There are no LLM HTTP requests in this path.
A tiny model might not reliably format tool calls, so LocalToolResponse returns plain text when strict JSON parsing fails, and the existing tool authorization still validates any requested call.
The model file is NOT included in the APK; model quality, memory use and response latency need a real Android device test.

Recommended small demonstration model: Qwen3-0.6B in .litertlm format from https://huggingface.co/litert-community/Qwen3-0.6B .
The owner must select the actual file; no source weights are downloaded or billed automatically.

## Open web research
SearxngConfiguration stores only the owner-entered HTTPS instance root and rejects credentials, paths, local hosts, and IP literals.
OpenSearxResearchTool queries that instance's /search?q=...&format=json. If unavailable (including JSON API 403), it tries existing keyless public search.
It fetches selected public HTTPS source pages via WebPageReaderNativeTool with DNS/rebinding protections and no internal network access.
Only the successfully fetched text (not uninspected snippets) is written to SQLCipher-backed Room through OfflineMemoryIndex.indexPublicWebExcerpt.
An on-device hashed-lexical 256-dimensional index supports approximate lookup; it is NOT neural semantic embeddings. Pages remain labelled UNVERIFIED_PUBLIC_WEB.
Web research inherently sends search terms to a configured SearXNG instance or a public search provider; it is not a fully offline operation.

## Attachment UX and privacy
CleanChatScreen now renders user-selected image/PDF thumbnails locally before Send; the owner can remove any individual attachment.
Send confirms selected file processing. The GeneralAttachmentIntake uses local OCR for images and scanned PDF pages. Unsupported binary files are reported as metadata only. It does not send image bytes to Gemini or DeepSeek in Clean V2 sovereign mode.

## Interface technical filtering
ChatPresentation filters recognized diagnostic and task status lines only in assistant bubbles; unchanged audit details remain in Room.
The filtering cannot guarantee removal of every possible arbitrary technical string from unconstrained model output. Unit tests cover common known formats and prevent stripping ordinary prose.

## Validation protocol
- Gradle testDebugUnitTest, Android lintDebug, assembleDebug, upload-artifact: GitHub CI.
- Device: Android 15 app launch; import selected .litertlm; enable airplane mode; send text; verify no HTTP from local inference; inspect local model hash; check SQLCipher readback.
- Device: select multiple images/PDFs and inspect thumbnail/removal before Send.
- Device/network: configure SearXNG that supports JSON and inspect resulting SQLCipher-saved excerpts. Confirm no indexing on failed page fetch.
- Device: check memory use and latency for chosen CPU model and ensure no crash under low-memory conditions.
- Validate signing certificate compatibility before attempting an update over an existing app. CI success is not an on-device runtime guarantee.

## Sources
- LiteRT-LM Android docs: https://developers.google.com/edge/litert-lm/android
- LiteRT-LM Kotlin metadata compatibility: https://github.com/google-ai-edge/LiteRT-LM/blob/main/docs/api/kotlin/getting_started.md
- Official SearXNG API: https://docs.searxng.org/dev/search_api.html
