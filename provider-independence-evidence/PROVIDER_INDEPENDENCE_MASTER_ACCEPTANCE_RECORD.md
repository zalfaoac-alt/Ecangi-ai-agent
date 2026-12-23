# EAGLE MASTER — Provider Independence: integration record

Status: phase ACCEPTED FOR INTEGRATION by GPT (2026-12-23); integrated candidate frozen, final independent verification PENDING.
Not a final application acceptance. No merge to main, no release, no public APK publication.
Owner authorization: "EAGLE — OWNER INTEGRATION AUTHORIZATION", 2026-12-23 01:29 Asia/Beirut.

## Heads
- Accepted candidate: provider-independence @ 4f6293045b50c72115e12c6e1122b82c0c2bb082 (PIN-01 to PIN-09 CLOSED).
- Base before the merge: eagle-final-premerge @ 6c4671bb8e850f9f849f3eed855914b5857de284.
- Merge commit: fd573af8cb5d21ea41cfa73cdd00ca0ee27fb2a0 (tree identical to the accepted candidate).
- FROZEN INTEGRATED CANDIDATE: eagle-final-premerge @ e7326f8672ca6165475993f04bb92f048f6f2f56
  (code commit 388af9a013539d024c5a1c1ef5409ff0adfd4ee9, plus its audit-only child).

## Changes after the accepted candidate
No production file and no Android test changed. Seven files: three unit test files and four quality or audit records.
- GmailFoldersTest: 4 new tests (opening a mail, a conversation, an attachment; a reply certainly not sent).
- InsightPortsTest: 1 new test (exact budget under competition; removes a timing-dependent coverage branch).
- MemoryBackupTest: export time fixed in one test; its assertions kept, one added.

## Gates on e7326f86, all SUCCESS
| Gate | Run | Result |
|---|---|---|
| Minimal Core (JVM, Lint, ratchet, APK) | 51205927257 | 3195 passed, 0 failed, 1 skipped |
| JVM unit tests | 51205927467 | success |
| Quality Gate | 51205927512 | success |
| Android API 34 and 35 | 51205927323 | 168 passed, 0 failed, 1 skipped each |
| Encrypted memory transfer | 51205927268 | success |

Kover LINE 19805/28394 (69.7507%, floor was 69.7078%); BRANCH 18611/30916 (60.1986%, floor was 59.9973%).
Detekt 6705 (was 6708). No limit raised, no rule disabled, no test removed.

## Failed runs on the way, with causes
- 51198101655 and 51199488668 (staging, measurement): expected stop at the reviewed denominator. The first showed LINE at
  69.6767%, below the floor; tests were added, the floor was not lowered.
- 51200386501 on f02b9466: BRANCH one below the floor; InsightPorts.kt:119 was reached only by chance. Test added.
- 51203068630 on 97366ac5: MemoryBackupTest failed because the clock contained the searched digits (epoch 1797984111,
  2026-12-23T00:01:51Z). Not a leak. Emulator run 51203068782 on that head was cancelled by Claude as superseded.

## Private APK (debug build, for the owner's phone only)
- Artifact 17611001121 of run 51205927257, app-debug.apk, 53955033 bytes, expires 2027-01-06.
- SHA-256 ea0b9954700c9208084779096933b646890becde1d9c08663b83fad51446b6c0
- Package org.ignacio.aiagent, version 10000, minSdk 26, targetSdk 34, signature scheme v2, debuggable.
- Compared with the APK of 6c4671bb: same signing certificate, same permissions, same components; no API key pattern
  found in dex or assets; lineage starts at e7326f86.
- The repository is public, so any signed-in GitHub user can download this artifact until it expires or is deleted.

## Disclosed limits
- Audio transcription, phone-photo analysis and scanned PDF pages still depend on Gemini only.
- When Gemini answers instead of DeepSeek in the chat, it sees only the current question.
- A Stop after a send truly started leaves OUTCOME_UNKNOWN; the mail is never resent automatically.
- ChatEndToEndTest.malformedModelResponseNeverLeaksRawText failed once on API 35 (run 51120184905) and passed since;
  root cause not established.

## NOT_TESTED, open for the phone
- A live backup provider: exam, chat with and without consent, main-mind switch.
- Live Gmail over IMAP and SMTP: read, search, attachment, send, reply, Stop during a send.
- Behaviour on the owner's phone.
