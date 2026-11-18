# Ignacio General Intent Chat Core — implementation notes

## Baseline and objective
Based on the free intelligence suite commit aed890b1669ba1ec3f1545f3c63811aea7b21c99.
This iteration replaces the prominent task/feature buttons with a conversation-first Android Compose UI and preserves the dynamic NativeToolOrchestrator.

## Primary user flow
- Type a natural-language goal, or choose up to four documents via the "+" picker and send a request.
- Text-only requests enter UnifiedTaskEngine and the registered model chooses relevant NativeTools. The model may plan multiple research and execution steps using supported tools.
- Attached files enter GeneralAttachmentIntake. Supported formats are processed locally, including bundled Latin ML Kit OCR for images and rendered PDF pages. Image-only content may use configured AI vision providers when local OCR has no text.
- Extracted document evidence is bounded to 23,000 characters, stored with its task in the existing SQLCipher-backed Sovereign Room database, and supplied to the general tool orchestration path.
- Unknown binary formats remain metadata-only; no unsupported content parser is claimed.
- Conversation bubbles hide internal task IDs, state enums and execution receipts. Evidence and task state remain in the database audit ledger. Sensitive operations still require exact owner approval.
- Tools, credentials and SAF folder permissions are accessible from the overflow menu.

## Boundaries
- No unlimited arbitrary code execution or permission bypass is introduced.
- Existing system- and Android-level controls remain effective.
- Successful CI demonstrates the configured test, lint and APK assembly pipeline, not on-device SQLCipher/ML Kit correctness.

## Runtime acceptance tests
1. Successful Gradle tests, Android Lint and APK packaging.
2. Android 15: open encrypted Room and verify read-back after restart.
3. Natural-language web research (no special command prefix); verify evidence URLs and a clean chat answer.
4. Attach a text, PDF and image file and request a multi-step task; verify tool usage and truthful limitations.
5. Verify approval dialogs on sensitive operations and no writes when denied.
6. Verify no Task ID, REPORTED or internal receipt appears in the default chat UI.
7. Verify selected file data is not sent before Send, and no unsupported format is falsely parsed.
