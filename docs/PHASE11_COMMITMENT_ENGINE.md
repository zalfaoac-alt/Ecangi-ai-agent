# Phase 11: commitment and follow-up engine

Extends the Promises Tracker in place. One register (`promises.json`), one new state file
(`commitment_engine.json`: the owner's choices and search progress, never backed up). No new dependency, permission,
connector or learning store. All paths are under `app/src/main/java/org/ecangi/agent/iaaa/promises/` unless named.

## How a round works

`CommitmentWorker` (WorkManager, survives restart) → `CommitmentRuntime` (one round at a time, module lease, Stop) →
`CommitmentEngine.round`: search what is due → understand → compare with later messages → lifecycle → drafts →
alerts and briefing. A mail notification, a new chat message, or restored network brings the next round forward.
The model proposes; code accepts only exact quotes, known sources, proven speakers and dates with words behind them.

## Requirements

| Id | Before this branch | Now | Main test |
|---|---|---|---|
| P11-01 | Manual button, newest page only | `CommitmentMail`, `CommitmentWindows`, `CommitmentWorker` | `CommitmentMailTest`, `CommitmentWindowsTest` |
| P11-02 | Present for mail | Also chats, files, WhatsApp; wrong side can be turned | `CommitmentReaderTest`, `CommitmentOwnerTest` |
| P11-03 | Mail prompt only | `CommitmentReader`; measured on `CommitmentCorpus` | `CommitmentReaderTest`, exam `commitments` |
| P11-04 | OPEN, DONE, DISMISSED | 12 stages, versions, history: `CommitmentLifecycle` | `CommitmentLifecycleTest` |
| P11-05 | Missing | `CommitmentReconciler`, strong proof only | `CommitmentReconcilerTest` |
| P11-06 | Tomorrow, Friday, full dates | `CommitmentDetails`: any stated date, hour, zone, window, repeat | `CommitmentDetailsTest` |
| P11-07 | Rejected or flagged | CONDITIONAL with its exact condition | `CommitmentDetailsTest` |
| P11-08 | Missing | `CommitmentPriority`, each level with reasons | `CommitmentPriorityTest` |
| P11-09 | Manual reminder | `CommitmentNotices`, `CommitmentAlerts`, quiet hours | `CommitmentNoticesTest` |
| P11-10 | Missing | Day 1, 3 and 7, once each; snooze; six per alert | `CommitmentNoticesTest` |
| P11-11 | Source and quote on the row | Proof on every evidence change; file and mail open | `CommitmentTrackCodecTest`, `CommitmentDetailsViewTest` |
| P11-12 | Review flag | CONFIRMED is the owner's word only | `CommitmentReaderTest`, `CommitmentOwnerTest` |
| P11-13 | Missing | `CommitmentPeople`; same names shown, never joined | `CommitmentPeopleTest` |
| P11-14 | Missing | `CommitmentConflicts`, six kinds with advice | `CommitmentConflictsTest` |
| P11-15 | Missing | `CommitmentLinks`; circles refused | `CommitmentLinksTest` |
| P11-16 | Gmail | Gmail, chats, WhatsApp Business, files, calendar | `CommitmentChatsTest`, `CommitmentFilesTest`, `CommitmentWhatsAppTest` |
| P11-17 | Missing | `CommitmentBriefing`, daily, names unchecked sources | `CommitmentBriefingTest` |
| P11-18 | Missing | `CommitmentAnswers` through `commitments_query` | `CommitmentAnswersTest`, `CommitmentModuleTest` |
| P11-19 | Missing | `CommitmentDrafts`; the owner sends through Android's share sheet | `CommitmentDraftsTest` |
| P11-20 | Missing | `CommitmentLessons` writes to the existing `Lessons` store | `CommitmentLessonsTest` |
| P11-21 | Register backed up and sealed | The track travels inside the same rows | `CommitmentTrackCodecTest`, `CommitmentStateStoreTest` |
| P11-22 | Missing | The whole round without a request | `CommitmentEngineTest`, `CommitmentAcceptanceTest` (Android) |

## The owner's controls

Sources on or off; allowed folders and blocked folders (Android's folder picker, read only); search pace and alert pace
(30 minutes, 1 hour, 3 hours, twice a day, daily); briefing hour; days of notice; first search depth; escalation;
automatic update on strong proof; drafts; learning. A blocked folder that can no longer be recognised stops all file
reading.

## Limits to keep in view

- WhatsApp Business is read only when the owner opens a conversation: its access key is not stored by design.
- Android may delay background work. Nothing is lost; the round continues from its saved progress.
- A work mailbox needs the owner's approval on each use, so it is not read in the background.
- Scanned PDFs without text are not read here (OCR asks the owner first).
- The corpus was written by the author of this engine; an independent one is still needed.
- Predictive Intelligence is not on this branch. When both are merged, only one of them may announce a commitment.
- `minimal-core-apk` needs reviewed Kover denominators for the new code; the floors themselves are met.
