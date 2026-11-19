# Ignacio AI Agent — Minimal Core Recovery

Source commit: e94f373abf99b6c3dab085857b1802f11c33a8c6.

This branch contains the native Android app with the original IAAACore,
DeepSeekNativeProvider, ArithmeticNativeTool, WebSearchNativeTool, 
ReadFileNativeTool, SaveToFileNativeTool, SessionToolApproval and a
minimal CleanChatScreen.

The chat history is persisted locally in private app preferences.
DeepSeek API keys use the existing encrypted GroqKeyStore.
Saving text files requires an explicit on-screen approval.
There are no Gmail, media, local model, hybrid router, background workers
or other autonomous integrations in this recovery build.

Validation: GitHub Actions testDebugUnitTest and assembleDebug.
An Android build success does not replace an on-device startup test.
