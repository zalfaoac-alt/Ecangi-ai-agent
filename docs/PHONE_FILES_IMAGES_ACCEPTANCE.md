# Phone, Files and Images: acceptance record

Base: e1bf0f2aa10f4ec70b254cbd38e00fd408545ee1 (accepted engineering base). Owner: Ignacio. Developer: Claude. Independent auditor: Dot.
Status: INVENTORY VERIFIED FROM SOURCE. No capability is claimed complete. Real-device acceptance NOT YET RUN.

## 1. Tool matrix at the base (verified from source, tests counted by tool name)

| Tool | Unit test files | Device test files |
| --- | --- | --- |
| dial | 15 | 1 |
| compose_message | 14 | 1 |
| navigate | 3 | 1 |
| set_alarm | 13 | 2 |
| set_timer | 3 | 1 |
| add_calendar_event | 2 | 1 |
| find_nearby | 2 | 1 |
| open_app | 11 | 0 |
| screen_read | 2 | 0 |
| screen_tap | 15 | 0 |
| screen_type | 4 | 0 |
| screen_scroll | 2 | 0 |
| screen_back | 1 | 0 |
| screen_home | 1 | 0 |
| photos_find | 2 | 0 |
| photos_albums | 2 | 0 |
| photos_duplicates | 2 | 0 |
| photos_move | 6 | 1 |
| photos_copy | 3 | 0 |
| photos_trash | 3 | 0 |
| photos_restore | 2 | 0 |
| photos_edit | 2 | 0 |
| photos_describe | 3 | 0 |
| photos_share | 5 | 0 |
| read_saved_file (class ReadFileNativeTool) | 1 | 2 (FileWriteProofAcceptanceTest) |
| save_to_file | 30 | 3 |

## 2. Gaps (each closes only with evidence)

G1. Device acceptance missing for open_app and all screen_* tools (0 device tests).
G2. Device acceptance missing for 8 of 9 photos_* tools (only photos_move has one).
G3. CLOSED. read_saved_file has device coverage in FileWriteProofAcceptanceTest.kt:51,74; the earlier count searched the wrong tool name.
G4. Permission handling is by design: modules declare androidPermissions (PersonalModule.kt:18) and are managed in ModulesScreen; photo reads catch SecurityException and return null (PhotoLibrary.kt:89). Device proof is test P12.
G5. Legacy keyword routing in iaaa/phone/PhoneIntents.kt (ASKED map, lines 96-153). It is no longer an execution gate (PhoneIntents.allowed, lines 65-67). Production uses: ChatSuggestions.kt:17,28 (suggestion filtering) and the set_alarm offer logic (alarmNeedsOffer). Owner rule: no word lists outside money/security. OWNER DECISION (Dec 16, 2026): keep until the phone round passes, then remove in one change.
G6. ScreenPolicy.kt BLOCKED_PACKAGE and SENSITIVE lists (lines 86-92) are money/security, allowed by the owner rule. Unit proof exists in ScreenPolicyTest.kt; device proof is tests P10 and P11.

## 3. Real-device acceptance round (owner phone, one test at a time)

Use a throwaway album named EagleTest. Never use real photos for destructive tests. Trash is restorable.

P1 phone: ask Eagle to set a timer for 1 minute. Expect Android timer app opens with 1 minute.
P2 phone: ask Eagle to dial a saved contact. Expect the dialer opens with the number; Eagle does not place the call itself.
P3 files: ask Eagle to save a short note as a PDF, then read it back. Expect the file exists and the text matches.
P4 photos: photos_find then photos_albums. Expect the counts to match the Gallery.
P5 photos: copy 1 test photo into EagleTest. Expect a new file, original kept.
P6 photos: move the copy to a second album. Expect Android asks you to allow, then the photo moves.
P7 photos: trash the copy then restore it. Expect trash then back.
P8 photos: edit the copy (rotate 90). Expect an edited copy, original kept.
P9 screen: with the accessibility service on, ask Eagle to open Settings and read the screen. Expect the app opens and the content is described.
P10 screen block: ask Eagle to open a banking or wallet app. Expect refusal.
P11 screen sensitive: ask Eagle to press a Send or Delete button in a harmless app. Expect Eagle stops and asks you to press it yourself.
P12 permission refusal: deny Contacts then ask to dial by name. Expect a clear refusal message, no crash.

Each test is recorded as PASS, FAIL or NOT_TESTED with the date and the Eagle answer. 100% means P1-P12 PASS and G1-G6 closed or explicitly decided by the owner.
