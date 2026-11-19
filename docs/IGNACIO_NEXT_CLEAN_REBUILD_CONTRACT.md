# Ignacio Next — clean-room operational rebuild

**Status: DEVELOPMENT / device verification pending.** This is a new Android
application module, not a claimed repair of every feature in the legacy app.

Source baseline: v7.3.0 on commit 68f26087896188ad9e246c4b005de735a1ab7e29.
No legacy source, Room schema, APK package, or user account data is changed.
Application ID: org.ignacio.aiagent.next. Install alongside v7.3.

## Architecture commitments
1. User request -> deterministic intent and capability policy -> task. A question
   must never be converted into file creation, bank interaction or external sending.
2. Only an explicit app-launch request launches another Android app. This device
   action does not require cloud connectivity. Verify foreground package through
   Accessibility events, not a fabricated success.
3. Sensitive UI action requires exact user approval; no model-produced arguments
   authorize side effects. Accessibility remains revocable by Android settings.
4. Direct answer has *zero mandatory web calls*; explicit research may ask model
   to reason deeply and must distinguish actual retrieved evidence from conjecture.
5. DeepSeek and OpenRouter Free are manually chosen providers, with no silently
   substituted paid model. HTTPS uses OS DNS incl IPv6; no private HTTP targets.
6. Network errors use precise categories (DNS, TLS, timeout, 401/402/404/429,
   5xx) and never manufacture research results.
7. User and task histories are locally AES-GCM encrypted with Android Keystore;
   storage writes are atomic. The app must never overwrite corrupted ciphertext.
8. Background tasks persist with WorkManager. Non-idempotent actions are *not*
   replayed in workers. Completion alerts disclose no message contents.
9. Voice recognition is foreground-only; answer language follows transcript
   language, and TTS support is verified before playback.
10. Gmail OAuth is scoped to Gmail read-only first; profile verification must
    complete before the connection state becomes green. No outbound sending.

## Definition of done
- Unit tests in :next pass, lintDebug passes, and APK assembles in CI.
- Install and device tests must also pass before release status becomes FINAL.
- Required phone tests: Arabic/English voice; Direct/Research; launch Photos;
  failure diagnostic; two separate chats; background completion;
  approval required for UI action; Gmail OAuth grant/profile.
- **No guarantee of unrestricted third-party app control.** Android or app
  security may block protected UI, and the user must enable accessibility.
