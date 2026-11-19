# Ignacio v7.2.0 — Conversational autonomy increment

Baseline: v7.1.3, commit 19c975eb29e35ad0c3e534ddfbb5ab9548f8df93.
This release preserves the existing task queue, encrypted Room memory, metered-provider routing, approval gates, app resolution, and rich text renderer.

## Shipped changes
- Foreground voice session using Android SpeechRecognizer and TextToSpeech.
- Three explicit spoken languages: ar-LB, en-US, fr-FR. The installed Android recognition and TTS engines determine actual language support.
- Voice transcript goes through CleanChatViewModel.submitVoiceTranscript -> normal send -> UnifiedTaskEngine. The voice path cannot bypass tool approvals.
- After the next assistant reply is persisted to the chat, voice reads a bounded spoken version while retaining the complete detailed text.
- Speech playback completion offers automatic listening for a follow-up utterance; users can interrupt via Speak and end via End.
- The microphone is not used for always-on background recording. Session ends when the chat Activity stops, while already-queued tasks remain in WorkManager.
- Non-sensitive task completion or approval-needed notifications use Android NotificationManager, when POST_NOTIFICATIONS is granted. Notifications never contain prompts, email content, API keys, or file names.
- No vendor API keys included and no automatically authorized payments/messages.

## Acceptance checklist
1. On Android 15, grant the microphone permission using the Android prompt, select ar-LB and say a task. Verify the transcript appears as a user chat message exactly once.
2. Verify the task is queued in WorkManager, processed using the existing provider and the persisted chat response is voiced once without changing the complete on-screen answer.
3. Verify follow-up spoken turns refer to earlier chat context.
4. During spoken playback, tap Speak to interrupt and speak another utterance. Tap End to stop recording and TTS.
5. Deny RECORD_AUDIO: verify typed chat continues functioning.
6. Choose en-US and fr-FR: verify language selection and report if installed Android speech/TTS models are missing.
7. Leave the Activity during a queued task: microphone stops, background task continues within Android scheduling limits, and completion posts an impersonal notification if Android notification access has been granted.
8. Approvals for external actions, finance, media deletion, and accessibility remain enforced for spoken commands.
9. Run all JVM tests, lintDebug and assembleDebug in CI; follow with on-device manual tests before marking voice operation verified.

## Not represented as achieved
- Human-level acoustic naturalness or full-duplex uninterrupted phone-call voice.
- Wake word and permanent background microphone.
- Guaranteed 24/7 tasks on an Android-only process.
- Automated real-world verification in every external third-party app.
- Direct live access from this app to a private ChatGPT session.

Those require separate authenticated provider/service integrations, Android foreground-service review, and independent device acceptance testing.
