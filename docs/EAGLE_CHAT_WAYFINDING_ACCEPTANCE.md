# EAGLE chat characters and question navigation

Baseline: `054dd9e3f94672a1454effb5015911ff589e7e62`, the candidate with the improved voice approval notification and task-result UI.

- The navigation rail is on the physical right, including in right-to-left chats. The up and down actions go to the beginning and latest content respectively. The question ladder indexes the current chat's user messages, not assistant responses, and jumps to the exact selected message. It must not drag a reader away from an old question when new text arrives.
- Mishka and Leo are local illustrations. The avatar communicates the existing voice session state and does not have permission to listen, approve an action, start a session, invoke a provider, or unlock the screen. The app must not draw a character over unrelated apps.
- Changes are to in-app presentation and local voice choice. They do not implement proactive narration for every background-task transition.

## Verification

The dedicated Android 15 workflow uses synthetic local history and a voice-screen picker without a live Gemini session. The JVM suite and debug APK are verified on the same commit. Neither establishes Realme C67 acceptance or actual recognition / provider audio. On the phone, test system RTL, large font, the keyboard open, a long thread with incoming replies, both character choices, and the visual difference among listening, approval, playback, and pause. No external message should be sent while testing navigation or changing the appearance.
