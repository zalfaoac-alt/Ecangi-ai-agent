# Ignacio Free Intelligence Suite — implementation and quality scope

Base commit: `58c37641b8efe94a07e49076dbc1cad8e231a9be`.
New Android application version: 6.4.0 (code 39).

## Runtime paths
- **Free web search**: type a query and choose **More → Free web**, or use `/search query`. Public DuckDuckGo HTML and Wikimedia results are returned as links only. No LLM/API key is used, and search results are not represented as verified content.
- **Offline OCR**: choose an image, then **More → OCR offline** or send `/ocr`. Uses bundled Latin-script ML Kit 16.0.1 on device. Recognized text is labelled unverified and saved to the existing SQLCipher Room memory/vector index. It does not contact an AI provider.
- **Episodic compaction**: WorkManager startup, after-conversation, and daily jobs generate bounded extractive digests from completed task records and recent chat/summary records. No source records are deleted or silently promoted to approved facts.
- **Local export**: choose a PDF, CSV or Markdown quick export of the latest assistant answer from **More**; Android's Save As document picker lets the owner choose the destination. `/export PDF`, `/export CSV` and `/export MARKDOWN` create private files and can then be saved using the generated-file control. `export_local_document` is a permission-gated agent tool.
- **Workflow profiles**: Admin, Technical and Research chips immediately persist the selected style. Registered tools and approval rules remain unchanged.

## Known scope
- ML Kit bundled model recognizes Latin-script text; Arabic-script OCR is **not** provided by this model. The feature should not be advertised as multilingual Arabic recognition.
- Local vectors are approximate lexical hashing, not a trained neural embedding model.
- Search uses public endpoints and requires network; public access is not guaranteed.
- PDF uses Android's built-in renderer; Arabic right-to-left fidelity and typography require device testing.
- GitHub CI validates tests, lint and APK assembly; native SQLCipher opening, offline OCR quality, and PDF appearance additionally require Android-device testing.
- Private exports remain inside Ignacio until the user selects a destination. No payments, outbound messages or destructive file operations are introduced.
